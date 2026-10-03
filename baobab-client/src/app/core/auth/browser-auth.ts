import { DestroyRef, Injectable, inject, signal } from '@angular/core';
import { HttpClient, HttpHeaders } from '@angular/common/http';
import { Router } from '@angular/router';
import { firstValueFrom } from 'rxjs';
import { RequestContextService } from './request-context.service';
import { RealtimeService } from '../realtime/realtime.service';
import { silentHttpContext } from '../interceptors/http-context-tokens';

export interface AuthenticatedUser {
  id: string; username: string; email?: string; displayName?: string; tenantId: string;
  roles: string[]; metadata: Record<string, unknown>;
}
interface LoginSession { accessToken: string; expiresAt: string; user: AuthenticatedUser; }

@Injectable({
  providedIn: 'root',
})
export class BrowserAuth {
  private readonly http = inject(HttpClient);
  private readonly context = inject(RequestContextService);
  private readonly router = inject(Router);
  private readonly realtime = inject(RealtimeService);
  private readonly identity = signal<AuthenticatedUser | null>(null);
  private expiry = 0;
  private timer: ReturnType<typeof setTimeout> | undefined;
  readonly user = this.identity.asReadonly();

  constructor() { inject(DestroyRef).onDestroy(() => clearTimeout(this.timer)); }

  hasSession(): boolean {
    return !!this.context.accessToken() && !!this.user() && this.expiry > Date.now()
      && this.user()?.tenantId === this.context.tenantId();
  }

  async login(username: string, password: string, tenant: string): Promise<void> {
    const response = await firstValueFrom(this.http.post<LoginSession>('/api/auth/login', { username, password },
      { headers: new HttpHeaders({ 'X-Baobab-Tenant': tenant }), context: silentHttpContext() }));
    const expires = Date.parse(response.expiresAt);
    if (!response.accessToken || response.user?.tenantId !== tenant || !Number.isFinite(expires) || expires <= Date.now()) {
      throw new Error('Invalid authentication response');
    }
    this.clear();
    this.identity.set(response.user);
    this.expiry = expires;
    this.context.updateContext({ tenantId: tenant, actor: response.user.username, accessToken: response.accessToken });
    this.timer = setTimeout(() => { this.clear(); void this.router.navigateByUrl('/login'); },
      Math.min(expires - Date.now(), 2147483647));
  }

  async logout(): Promise<void> {
    try {
      if (this.context.accessToken()) await firstValueFrom(this.http.post('/api/auth/logout', {}, { context: silentHttpContext() }));
    } finally {
      this.clear();
      await this.router.navigateByUrl('/login');
    }
  }

  clear(): void {
    clearTimeout(this.timer);
    this.expiry = 0;
    this.identity.set(null);
    this.context.clearToken();
    this.realtime.disconnect();
  }
}
