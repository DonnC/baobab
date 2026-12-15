import { TestBed } from '@angular/core/testing';
import { provideTestBranding } from '../branding/branding.testing';
import { HttpClient, provideHttpClient, withInterceptors } from '@angular/common/http';
import { provideHttpClientTesting, HttpTestingController } from '@angular/common/http/testing';
import { Router } from '@angular/router';
import { BrowserAuth } from './browser-auth';
import { RequestContextService } from './request-context.service';
import { authInterceptor } from '../interceptors/auth.interceptor';
import { tenantInterceptor } from '../interceptors/tenant.interceptor';
import { deploymentInterceptor } from '../interceptors/deployment.interceptor';
import { STORAGE_CONTEXT_KEY } from '../../utils/constants/local-storage.const';
import { SchemaCacheService } from '../../data-access/cache/schema-cache.service';
import { DocumentDraftStateService } from '../../features/document-view/document-draft-state.service';

describe('Browser authentication', () => {
  let auth: BrowserAuth;
  let http: HttpTestingController;
  beforeEach(() => {
    localStorage.clear();
    TestBed.configureTestingModule({ providers: [provideTestBranding(), 
      provideHttpClient(withInterceptors([tenantInterceptor, authInterceptor, deploymentInterceptor])), provideHttpClientTesting(),
      { provide: Router, useValue: { navigateByUrl: jasmine.createSpy().and.resolveTo(true) } }
    ] });
    auth = TestBed.inject(BrowserAuth);
    http = TestBed.inject(HttpTestingController);
  });
  afterEach(() => { http.verify(); localStorage.clear(); document.querySelector('meta[name="baobab-base-path"]')?.remove(); });
  it('prefixes local API calls without losing authentication or prefixing twice', () => {
    const meta = document.createElement('meta');
    meta.name = 'baobab-base-path'; meta.content = '/baobab'; document.head.appendChild(meta);
    TestBed.inject(RequestContextService).updateContext({ accessToken: 'private-token', tenantId: 'tenant-a' });
    for (const path of ['/api/document/Task', '/baobab/api/document/Task']) {
      TestBed.inject(HttpClient).get(path).subscribe();
      const request = http.expectOne('/baobab/api/document/Task');
      expect(request.request.headers.get('Authorization')).toBe('Bearer private-token');
      expect(request.request.headers.get('X-Baobab-Tenant')).toBe('tenant-a');
      request.flush({});
    }
  });
  it('a must-change session is flagged until the password change replaces it', async () => {
    const pending = auth.login('alice', 'given-password', 'tenant-a');
    http.expectOne('/api/auth/login').flush({ expiresAt: new Date(Date.now() + 60000).toISOString(),
      user: { id: 'id', username: 'alice', tenantId: 'tenant-a', roles: [], metadata: { passwordChangeRequired: true } } });
    await pending;
    expect(auth.passwordChangeRequired()).toBeTrue();
    const change = auth.changePassword('given-password', 'my-own-password-1');
    const request = http.expectOne('/api/auth/password');
    expect(request.request.body).toEqual({ current_password: 'given-password', new_password: 'my-own-password-1' });
    request.flush({ expiresAt: new Date(Date.now() + 60000).toISOString(),
      user: { id: 'id', username: 'alice', tenantId: 'tenant-a', roles: [], metadata: {} } });
    await change;
    expect(auth.passwordChangeRequired()).toBeFalse();
    expect(auth.hasSession()).toBeTrue();
  });
  it('authenticates against the selected tenant and never holds the session token', async () => {
    const pending = auth.login('alice', ' password ', 'tenant-a');
    const request = http.expectOne('/api/auth/login');
    expect(request.request.body.password).toBe(' password ');
    expect(request.request.headers.get('X-Baobab-Tenant')).toBe('tenant-a');
    expect(request.request.headers.has('X-Baobab-Actor')).toBeFalse();
    request.flush({ accessToken: 'opaque-token', expiresAt: new Date(Date.now() + 60000).toISOString(),
      user: { id: 'id', username: 'alice', tenantId: 'tenant-a', roles: [], metadata: { department: 'Ops' } } });
    await pending;
    expect(auth.hasSession()).toBeTrue();
    expect(TestBed.inject(RequestContextService).accessToken()).toBeNull();
    expect(TestBed.inject(RequestContextService).browserSession()).toBeTrue();
    expect(localStorage.getItem(STORAGE_CONTEXT_KEY)).not.toContain('opaque-token');
  });
  it('restores a cookie session after a reload, or reports none', async () => {
    const restored = auth.restore();
    http.expectOne('/api/auth/me').flush({ id: 'id', username: 'alice', tenantId: 'default', roles: [], metadata: {} });
    expect(await restored).toBeTrue();
    expect(auth.user()?.username).toBe('alice');
    auth.clear();
    const missing = auth.restore();
    http.expectOne('/api/auth/me').flush({}, { status: 401, statusText: 'Unauthorized' });
    expect(await missing).toBeFalse();
    expect(auth.hasSession()).toBeFalse();
  });
  it('forgets what the last person loaded when the session ends', () => {
    const schemas = TestBed.inject(SchemaCacheService);
    const drafts = TestBed.inject(DocumentDraftStateService);
    spyOn(schemas, 'clearAll').and.callThrough();
    drafts.setCopyDraft('Invoice', { customer: 'C-1' });
    auth.clear();
    expect(schemas.clearAll).toHaveBeenCalled();
    expect(drafts.consumeDraft('Invoice')).toBeNull();
  });
  it('does not grant a session or change tenant on failed login', async () => {
    const pending = auth.login('alice', 'wrong', 'tenant-a');
    http.expectOne('/api/auth/login').flush({ message: 'Invalid credentials' }, { status: 401, statusText: 'Unauthorized' });
    await expectAsync(pending).toBeRejected();
    expect(auth.hasSession()).toBeFalse();
    expect(TestBed.inject(RequestContextService).tenantId()).toBe('default');
  });
  it('revokes the server session on logout and clears local authentication', async () => {
    const pending = auth.login('alice', 'password', 'default');
    http.expectOne('/api/auth/login').flush({ accessToken: 'opaque-token', expiresAt: new Date(Date.now() + 60000).toISOString(),
      user: { id: 'id', username: 'alice', tenantId: 'default', roles: [], metadata: {} } });
    await pending;
    const logout = auth.logout();
    const request = http.expectOne('/api/auth/logout');
    expect(request.request.headers.has('Authorization')).toBeFalse();
    request.flush(null, { status: 204, statusText: 'No Content' });
    await logout;
    expect(auth.hasSession()).toBeFalse();
    expect(TestBed.inject(RequestContextService).accessToken()).toBeNull();
  });
  it('discards historical storage tokens rather than silently trusting them', () => {
    localStorage.setItem(STORAGE_CONTEXT_KEY, JSON.stringify({ tenantId: 'default', actor: 'admin@baobab.local', accessToken: 'old-token' }));
    const context = new RequestContextService();
    expect(context.accessToken()).toBeNull();
    expect(context.actor()).toBe('');
    expect(context.tenantId()).toBe('default');
  });
  it('never sends session or tenant headers to an external API', () => {
    TestBed.inject(RequestContextService).updateContext({ accessToken: 'private-token', actor: 'alice' });
    TestBed.inject(HttpClient).get('https://external.example/api/data').subscribe();
    const request = http.expectOne('https://external.example/api/data');
    expect(request.request.headers.has('Authorization')).toBeFalse();
    expect(request.request.headers.has('X-Baobab-Tenant')).toBeFalse();
    request.flush({});
  });
  it('clears the browser even when server logout fails', async () => {
    const login = auth.login('alice', 'password', 'default');
    http.expectOne('/api/auth/login').flush({ expiresAt: new Date(Date.now() + 60000).toISOString(),
      user: { id: 'id', username: 'alice', tenantId: 'default', roles: [], metadata: {} } });
    await login;
    const pending = auth.logout();
    http.expectOne('/api/auth/logout').flush({}, { status: 503, statusText: 'Unavailable' });
    await expectAsync(pending).toBeRejected();
    expect(auth.hasSession()).toBeFalse();
    expect(TestBed.inject(RequestContextService).accessToken()).toBeNull();
  });
});
