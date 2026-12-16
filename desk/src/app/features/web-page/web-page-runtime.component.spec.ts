import { TestBed } from '@angular/core/testing';
import { loaded } from '../../../testing/time';
import { provideTestBranding } from '../../core/branding/branding.testing';
import { ActivatedRoute, Router, UrlSegment } from '@angular/router';
import { of } from 'rxjs';
import { WebPageRuntimeComponent } from './web-page-runtime.component';
import { BaobabHttpService } from '../../data-access/api/baobab-http.service';
import { RequestContextService } from '../../core/auth/request-context.service';
import { BrowserAuth } from '../../core/auth/browser-auth';
import { OverlayManagerService } from '../../shared/ui/dialog/overlay-manager.service';

const pageAt = (path: string, isPublic: boolean) => ({ name: 'test', title: 'Page', module: 'task',
  route_path: path, enabled: true, is_public: isPublic, template: '<p>Hello</p>',
  script: 'page.onCleanup(() => window.dispatchEvent(new Event("page-disposed")));', styles: '' });

const render = async (path: string, resolve: jasmine.Spy, signedIn: boolean) => {
  TestBed.configureTestingModule({ providers: [provideTestBranding(), 
    { provide: ActivatedRoute, useValue: { url: of([new UrlSegment(path, {})]) } },
    { provide: Router, useValue: { navigate: jasmine.createSpy(), navigateByUrl: jasmine.createSpy() } },
    { provide: BaobabHttpService, useValue: { resolveWebPage: resolve } },
    { provide: RequestContextService, useValue: { accessToken: () => null, browserSession: () => false, tenantId: () => 'test', actor: () => '' } },
    { provide: BrowserAuth, useValue: { restore: () => Promise.resolve(signedIn) } },
    { provide: OverlayManagerService, useValue: { showError: jasmine.createSpy() } }
  ] });
  const fixture = TestBed.createComponent(WebPageRuntimeComponent);
  fixture.autoDetectChanges();
  await loaded(fixture);
  return fixture;
};

describe('WebPageRuntimeComponent', () => {
  it('uses the public resolver for anonymous visitors and disposes page resources', async () => {
    const resolve = jasmine.createSpy().and.returnValue(of(pageAt('/public', true)));
    const cleanup = jasmine.createSpy();
    window.addEventListener('page-disposed', cleanup);
    const fixture = await render('public', resolve, false);
    expect(resolve).toHaveBeenCalledOnceWith('/public', true);
    expect(fixture.nativeElement.textContent).toContain('Hello');
    fixture.destroy();
    expect(cleanup).toHaveBeenCalledTimes(1);
    window.removeEventListener('page-disposed', cleanup);
  });

  it('resumes a saved sign-in before opening a private page from a reload or a link', async () => {
    const resolve = jasmine.createSpy().and.returnValue(of(pageAt('/task/summary', false)));
    const fixture = await render('task/summary', resolve, true);
    expect(resolve).toHaveBeenCalledOnceWith('/task/summary');
    expect(fixture.nativeElement.textContent).toContain('Hello');
    fixture.destroy();
  });
});
