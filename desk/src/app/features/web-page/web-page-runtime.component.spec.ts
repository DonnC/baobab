import type { Mock } from "vitest";
import { TestBed } from '@angular/core/testing';
import { loaded } from '../../../testing/time';
import { provideTestBranding } from '../../core/branding/branding.testing';
import { ActivatedRoute, Router, UrlSegment } from '@angular/router';
import { of, throwError } from 'rxjs';
import { HttpErrorResponse } from '@angular/common/http';
import { BbOverlay } from '@baobab/ui-angular';
import { WebPageRuntimeComponent } from './web-page-runtime.component';
import { SchemaCacheService } from '../../data-access/cache/schema-cache.service';
import { BaobabHttpService } from '../../data-access/api/baobab-http.service';
import { RequestContextService } from '../../core/auth/request-context.service';
import { BrowserAuth } from '../../core/auth/browser-auth';

const pageAt = (path: string, isPublic: boolean) => ({ name: 'test', title: 'Page', module: 'task',
  route_path: path, enabled: true, is_public: isPublic, template: '<p>Hello</p>',
  script: 'page.onCleanup(() => window.dispatchEvent(new Event("page-disposed")));', styles: '' });

const render = async (path: string, resolve: Mock, signedIn: boolean, embedded = false, navigateByUrl = vi.fn(), navigate = vi.fn()) => {
  TestBed.configureTestingModule({ providers: [provideTestBranding(),
      { provide: ActivatedRoute, useValue: { url: of(path.split('/').map(part => new UrlSegment(part, {}))), snapshot: { data: { embedded } } } },
      { provide: Router, useValue: { navigate, navigateByUrl } },
      { provide: BaobabHttpService, useValue: { resolveWebPage: resolve } },
      { provide: RequestContextService, useValue: { accessToken: () => null, browserSession: () => false, tenantId: () => 'test', actor: () => '' } },
      { provide: BrowserAuth, useValue: { restore: () => Promise.resolve(signedIn) } },
      { provide: BbOverlay, useValue: { showError: vi.fn() } },
      { provide: SchemaCacheService, useValue: { getSystemStatus: () => of(null) } }
    ] });
  const fixture = TestBed.createComponent(WebPageRuntimeComponent);
  fixture.autoDetectChanges();
  await loaded(fixture);
  return fixture;
};

describe('WebPageRuntimeComponent', () => {
  it('uses the public resolver for anonymous visitors and disposes page resources', async () => {
    const resolve = vi.fn().mockReturnValue(of(pageAt('/public', true)));
    const cleanup = vi.fn();
    window.addEventListener('page-disposed', cleanup);
    const fixture = await render('public', resolve, false);
    expect(resolve).toHaveBeenCalledTimes(1);
    expect(resolve).toHaveBeenCalledWith('/public', true);
    expect(fixture.nativeElement.textContent).toContain('Hello');
    fixture.destroy();
    expect(cleanup).toHaveBeenCalledTimes(1);
    window.removeEventListener('page-disposed', cleanup);
  });

  it('resumes a saved sign-in before opening a private page from a reload or a link', async () => {
    const resolve = vi.fn().mockReturnValue(of(pageAt('/task/summary', false)));
    const fixture = await render('task/summary', resolve, true);
    expect(resolve).toHaveBeenCalledTimes(1);
    expect(resolve).toHaveBeenCalledWith('/task/summary');
    expect(fixture.nativeElement.textContent).toContain('Hello');
    fixture.destroy();
  });

  it('moves a page set to show in Desk to its Desk address', async () => {
    const resolve = vi.fn().mockReturnValue(of({ ...pageAt('/task/summary', false), show_in: 'Desk' }));
    const navigateByUrl = vi.fn();
    const fixture = await render('task/summary', resolve, true, false, navigateByUrl);
    expect(navigateByUrl).toHaveBeenCalledWith('/desk/page/task/summary', { replaceUrl: true });
    fixture.destroy();
  });

  it('inside Desk, opens the page named after /desk/page', async () => {
    const resolve = vi.fn().mockReturnValue(of({ ...pageAt('/task/summary', false), show_in: 'Desk' }));
    const navigateByUrl = vi.fn();
    const fixture = await render('page/task/summary', resolve, true, true, navigateByUrl);
    expect(resolve).toHaveBeenCalledWith('/task/summary');
    expect(navigateByUrl).not.toHaveBeenCalled();
    expect(fixture.nativeElement.textContent).toContain('Hello');
    fixture.destroy();
  });

  it('asks a signed-out visitor to sign in for a page that is not public, then returns to it', async () => {
    const resolve = vi.fn().mockReturnValue(throwError(() => new HttpErrorResponse({ status: 403 })));
    const navigate = vi.fn();
    const fixture = await render('task/console', resolve, false, false, vi.fn(), navigate);
    expect(navigate).toHaveBeenCalledWith(['/login'], { queryParams: { returnUrl: '/task/console' }, replaceUrl: true });
    fixture.destroy();
  });
});
