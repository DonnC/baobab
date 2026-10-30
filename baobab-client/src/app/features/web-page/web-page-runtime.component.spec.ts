import { TestBed } from '@angular/core/testing';
import { ActivatedRoute, Router, UrlSegment } from '@angular/router';
import { of } from 'rxjs';
import { WebPageRuntimeComponent } from './web-page-runtime.component';
import { BaobabHttpService } from '../../data-access/api/baobab-http.service';
import { RequestContextService } from '../../core/auth/request-context.service';
import { OverlayManagerService } from '../../shared/ui/dialog/overlay-manager.service';

describe('WebPageRuntimeComponent', () => {
  it('uses the public resolver directly for anonymous visitors and disposes page resources', async () => {
    const resolve = jasmine.createSpy().and.returnValue(of({ name: 'test', title: 'Public', module: 'task',
      route_path: '/public', enabled: true, is_public: true, template: '<p>Hello</p>',
      script: 'page.onCleanup(() => window.dispatchEvent(new Event("page-disposed")));', styles: '' }));
    TestBed.configureTestingModule({ providers: [
      { provide: ActivatedRoute, useValue: { url: of([new UrlSegment('public', {})]) } },
      { provide: Router, useValue: { navigate: jasmine.createSpy(), navigateByUrl: jasmine.createSpy() } },
      { provide: BaobabHttpService, useValue: { resolveWebPage: resolve } },
      { provide: RequestContextService, useValue: { accessToken: () => null, browserSession: () => false, tenantId: () => 'test', actor: () => '' } },
      { provide: OverlayManagerService, useValue: { showError: jasmine.createSpy() } }
    ] });
    const cleanup = jasmine.createSpy();
    window.addEventListener('page-disposed', cleanup);
    const fixture = TestBed.createComponent(WebPageRuntimeComponent);
    fixture.autoDetectChanges();
    await fixture.whenStable();
    expect(resolve).toHaveBeenCalledOnceWith('/public', true);
    expect(fixture.nativeElement.textContent).toContain('Hello');
    fixture.destroy();
    expect(cleanup).toHaveBeenCalledTimes(1);
    window.removeEventListener('page-disposed', cleanup);
  });
});
