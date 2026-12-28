import { DestroyRef, Injectable, computed, inject, signal } from '@angular/core';
import { HttpClient, HttpHeaders } from '@angular/common/http';
import { Router } from '@angular/router';
import { firstValueFrom } from 'rxjs';
import { RequestContextService } from './request-context.service';
import { RealtimeService } from '../realtime/realtime.service';
import { silentHttpContext } from '../interceptors/http-context-tokens';
import { BrandingService } from '../branding/branding.service';
import { SchemaCacheService } from '../../data-access/cache/schema-cache.service';
import { DocumentDraftStateService } from '../../features/document-view/document-draft-state.service';
import { BrowserSession } from './browser-session';

export interface AuthenticatedUser {
  id: string; username: string; email?: string; displayName?: string; tenantId: string;
  roles: string[]; metadata: Record<string, unknown>;
}
interface LoginSession { expiresAt: string; user: AuthenticatedUser; }

/**
 * Desk signs in with an HttpOnly session cookie: scripts never hold the token, a reload restores the
 * session and activity keeps it alive. The server decides expiry and answers 401 when it ends.
 */
@Injectable({
  providedIn: 'root',
})
export class BrowserAuth {
  private readonly http = inject(HttpClient);
  private readonly context = inject(RequestContextService);
  private readonly router = inject(Router);
  private readonly realtime = inject(RealtimeService);
  private readonly branding = inject(BrandingService);
  private readonly schemas = inject(SchemaCacheService);
  private readonly drafts = inject(DocumentDraftStateService);
  private readonly session = inject(BrowserSession);
  private readonly identity = signal<AuthenticatedUser | null>(null);
  private restoring: Promise<boolean> | null = null;
  readonly user = this.identity.asReadonly();
  /** A first-time or reset password: the session may only change it. */
  readonly passwordChangeRequired = computed(() => this.identity()?.metadata?.['passwordChangeRequired'] === true);

  constructor() { inject(DestroyRef).onDestroy(() => this.clear()); }

  hasSession(): boolean {
    return !!this.user() && this.user()?.tenantId === this.context.tenantId();
  }

  /** Resumes a session from the cookie after a reload or in a new tab. */
  restore(): Promise<boolean> {
    if (this.hasSession()) return Promise.resolve(true);
    const session = this.session.current();
    this.restoring ??= firstValueFrom(this.http.get<AuthenticatedUser>('/api/auth/me', { context: silentHttpContext() }))
      .then(user => {
        // Signed out (or in as someone else) while this was on its way: it no longer describes this browser.
        if (!this.session.isCurrent(session) || user?.tenantId !== this.context.tenantId()) return false;
        this.start(user);
        return true;
      })
      .catch(() => false)
      .finally(() => { this.restoring = null; });
    return this.restoring;
  }

  async login(username: string, password: string, tenant: string): Promise<void> {
    const response = await firstValueFrom(this.http.post<LoginSession>('/api/auth/login', { username, password },
      { headers: new HttpHeaders({ 'X-Baobab-Tenant': tenant }), context: silentHttpContext() }));
    // The server may spell the workspace as it stores it (such as "default" for "Default").
    const signedInTo = response.user?.tenantId;
    if (!signedInTo || signedInTo.toLowerCase() !== tenant.toLowerCase()) {
      throw new Error('Invalid authentication response');
    }
    this.clear();
    this.context.updateContext({ tenantId: signedInTo });
    this.start(response.user);
  }

  /** Changes the signed-in user's password. A limited session is replaced by a full one. */
  async changePassword(currentPassword: string, newPassword: string): Promise<void> {
    const response = await firstValueFrom(this.http.post<LoginSession | null>('/api/auth/password',
      { current_password: currentPassword, new_password: newPassword }, { context: silentHttpContext() }));
    if (response?.user) this.start(response.user);
  }

  /** Whether the user signed in to other applications with this account; a page outside Desk lists them. */
  async usesApps(): Promise<boolean> {
    const apps = await firstValueFrom(this.http.get<unknown[]>('/api/connected-apps/mine', { context: silentHttpContext() }))
      .catch(() => []);
    return apps.length > 0;
  }

  async logout(): Promise<void> {
    try {
      if (this.hasSession()) await firstValueFrom(this.http.post('/api/auth/logout', {}, { context: silentHttpContext() }));
    } finally {
      this.clear();
      await this.router.navigateByUrl('/login');
    }
  }

  /**
   * Ends the browser session and forgets what it loaded: cached forms, documents, drafts, Link search results,
   * and every store registered with {@link BrowserSession.onEnd} (the inbox, the assistant's status). Answers to
   * requests made before this point are ignored.
   */
  clear(): void {
    this.session.end();
    this.identity.set(null);
    this.schemas.clearAll();
    this.drafts.clearAll();
    this.context.endBrowserSession();
    this.realtime.disconnect();
    void this.branding.load();
  }

  private start(user: AuthenticatedUser): void {
    this.identity.set(user);
    this.context.startBrowserSession(user.username);
    void this.branding.load(); // The workspace may brand itself.
  }
}
