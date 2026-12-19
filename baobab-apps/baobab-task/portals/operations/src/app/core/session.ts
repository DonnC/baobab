import { Injectable, computed, inject, signal } from '@angular/core';
import { Router } from '@angular/router';
import { BaobabApi, BaobabApiError, BaobabUser } from '@baobab/portal-sdk';

interface Permission {
  read: boolean;
  write: boolean;
  create: boolean;
}

/** Who is signed in, and every request made as them. The SDK keeps the token in memory, so a reload asks again. */
@Injectable({ providedIn: 'root' })
export class Session {
  private readonly router = inject(Router);
  private api = new BaobabApi('default');
  private readonly current = signal<BaobabUser | null>(null);
  private readonly permissions = signal<Record<string, Permission>>({});

  readonly user = this.current.asReadonly();
  /** Why the person is back on the sign-in page. */
  readonly notice = signal('');
  readonly canCreate = computed(() => !!this.permissions()['Task']?.create);
  readonly canWrite = computed(() => !!this.permissions()['Task']?.write);

  async signIn(username: string, password: string, tenant: string): Promise<void> {
    this.api = new BaobabApi(tenant.trim());
    await this.open(await this.api.login(username.trim(), password));
  }

  signInWithBaobab(clientId: string): Promise<void> {
    return this.api.signInWithBaobab({ clientId, redirectUri: document.baseURI });
  }

  /** Completes a sign-in that went through Baobab's own page, if that is how the portal was opened. */
  async finishSignIn(): Promise<void> {
    try {
      const user = await this.api.finishSignIn();
      if (user) await this.open(user);
    } catch (error) {
      this.notice.set(problem(error));
    }
  }

  async signOut(): Promise<void> {
    try {
      await this.api.logout();
    } catch {
      // The portal forgets the session even when the server cannot be reached.
    }
    await this.leave('');
  }

  /** The ID of the Connected App set up for this portal, or nothing when there is none. */
  async clientId(): Promise<string> {
    return (await this.api.request<{ client_id?: string }>('/api/task/portal/sign-in')).client_id ?? '';
  }

  async request<T>(path: string, options?: RequestInit): Promise<T> {
    try {
      return await this.api.request<T>(path, options);
    } catch (error) {
      if (error instanceof BaobabApiError && error.status === 401) await this.leave('Your session ended. Please sign in again.');
      throw error;
    }
  }

  /** A page of Desk, where everything the portal leaves out is. */
  deskUrl(path = ''): string {
    const local = ['127.0.0.1', 'localhost'].includes(location.hostname) && ['8080', '4300'].includes(location.port);
    return (local ? 'http://127.0.0.1:4200' : this.api.baseUrl + '/desk-ui') + '/desk' + path;
  }

  private async open(user: BaobabUser): Promise<void> {
    const status = await this.api.request<{ security?: { documents?: Record<string, Permission> } }>('/api/system/status');
    this.permissions.set(status.security?.documents ?? {});
    this.notice.set('');
    this.current.set(user);
  }

  private async leave(notice: string): Promise<void> {
    if (!this.current()) return;
    this.current.set(null);
    this.permissions.set({});
    this.notice.set(notice);
    await this.router.navigate(['/sign-in']);
  }
}

/** What to tell the person about a failed request. The server words its own refusals. */
export function problem(error: unknown): string {
  if (error instanceof BaobabApiError) {
    return (error.details as { detail?: string } | null)?.detail || error.message;
  }
  return error instanceof Error ? error.message : 'Something went wrong. Please try again.';
}
