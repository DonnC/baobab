import { Injectable, computed, inject, signal } from '@angular/core';
import { Router } from '@angular/router';
import { BaobabApi, BaobabApiError, BaobabUser } from '@baobab/web';

interface Permission {
  read: boolean;
  write: boolean;
  create: boolean;
}

/**
 * Who is signed in, and every request made as them. Baobab serves this portal on Desk's address, so it shares Desk's
 * session cookie: a reload or a new tab stays signed in, and scripts never hold the credential.
 */
@Injectable({ providedIn: 'root' })
export class Session {
  private readonly router = inject(Router);
  private api = Session.client('default');
  private readonly current = signal<BaobabUser | null>(null);
  private readonly permissions = signal<Record<string, Permission>>({});

  readonly user = this.current.asReadonly();
  /** Why the person is back on the sign-in page. */
  readonly notice = signal('');
  readonly canCreate = computed(() => !!this.permissions()['Task']?.create);
  readonly canWrite = computed(() => !!this.permissions()['Task']?.write);

  async signIn(username: string, password: string, tenant: string): Promise<void> {
    this.api = Session.client(tenant.trim());
    await this.open(await this.api.login(username.trim(), password));
  }

  signInWithBaobab(clientId: string): Promise<void> {
    return this.api.signInWithBaobab({ clientId, redirectUri: document.baseURI });
  }

  /**
   * When the portal opens: completes a sign-in that went through Baobab's own page, or carries on the session the
   * browser still has.
   */
  async finishSignIn(): Promise<void> {
    try {
      const user = (await this.api.finishSignIn()) ?? (await this.api.resume());
      if (user) await this.open(user);
    } catch (error) {
      this.notice.set(problem(error));
    }
  }

  private static client(tenant: string): BaobabApi {
    return new BaobabApi(tenant, undefined, { session: 'cookie' });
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
  /** A link into Desk: the server says where Desk is (the site address, or Desk on this server). */
  deskUrl(path = ''): string {
    const desk = document.querySelector('meta[name="baobab-desk-url"]')?.getAttribute('content') || this.api.baseUrl + '/desk-ui';
    return desk.replace(/\/$/, '') + '/desk' + path;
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
