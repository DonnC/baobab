import { TestBed } from '@angular/core/testing';
import { fakeTime } from '../../../testing/time';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ActivatedRoute, convertToParamMap, provideRouter } from '@angular/router';
import { BehaviorSubject } from 'rxjs';
import { AuditComponent } from './audit.component';
import { OverlayManagerService } from '../../shared/ui/dialog/overlay-manager.service';

describe('Audit workspace', () => {
  function setup(name = '', query: Record<string, string> = {}) {
    const params = new BehaviorSubject(convertToParamMap(name ? { name } : {}));
    TestBed.configureTestingModule({ imports: [AuditComponent], providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([]),
        { provide: OverlayManagerService, useValue: { showSuccess: vi.fn(), showError: vi.fn() } },
        { provide: ActivatedRoute, useValue: { paramMap: params, queryParamMap: new BehaviorSubject(convertToParamMap(query)) } }] });
    const fixture = TestBed.createComponent(AuditComponent), http = TestBed.inject(HttpTestingController);
    http.expectOne('/api/audit/access').flush({ read: true, installation: false });
    return { fixture, http, params };
  }
  it('queries bounded summaries with server filters and pagination', async () => {
    const { fixture, http } = setup('', { field: 'actor', q: 'reviewer', outcome: 'DENIED', category: 'SECURITY', page: '2' });
    const request = http.expectOne(request => request.url === '/api/document/AuditEvent');
    expect(request.request.params.get('limit')).toBe('25');
    expect(request.request.params.get('offset')).toBe('25');
    expect(request.request.params.get('fields')).not.toContain('details');
    expect(JSON.parse(request.request.params.get('filters')!)).toEqual([['actor', '=', 'reviewer'], ['outcome', '=', 'DENIED'], ['category', '=', 'SECURITY']]);
    request.flush([{ name: 'event-a', action: 'auth.login', outcome: 'DENIED', actor: 'reviewer' }], { headers: { 'X-Total-Count': '40' } });
    await Promise.resolve();
    await Promise.resolve();
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('26–26 of 40');
    expect(fixture.nativeElement.querySelector('select[aria-label="Activity search field"]').value).toBe('actor');
    expect(fixture.nativeElement.querySelector('select[aria-label="Activity outcome"]').value).toBe('DENIED');
    expect(fixture.nativeElement.querySelector('select[aria-label="Activity category"]').value).toBe('SECURITY');
    http.verify();
    fixture.destroy();
  });
  it('renders escaped read-only details without polling', fakeTime(async (tick) => {
    const { fixture, http } = setup('event-a');
    http.expectOne('/api/document/AuditEvent/event-a').flush({ name: 'event-a', action: 'custom.review', actor: '<script>bad</script>', outcome: 'COMPLETED', details: '{"safe":true}' });
    await tick();
    fixture.detectChanges();
    await tick(10000);
    expect(fixture.nativeElement.querySelector('script,input,textarea')).toBeNull();
    expect(fixture.nativeElement.textContent).toContain('<script>bad</script>');
    http.expectNone(request => request.url.startsWith('/api/'));
    http.verify();
    fixture.destroy();
  }));
  it('uses the separately checked installation endpoint', async () => {
    const { fixture, http } = setup('', { scope: 'installation' });
    http.expectOne(request => request.url === '/api/audit/installation').flush([]);
    await Promise.resolve();
    await Promise.resolve();
    fixture.detectChanges();
    http.expectNone(request => request.url === '/api/document/AuditEvent');
    expect(fixture.nativeElement.querySelector('a[aria-label="Default document view"]')).toBeNull();
    http.verify();
    fixture.destroy();
  });
  it('clears previous evidence if access is revoked', async () => {
    const { fixture, http } = setup('event-a');
    http.expectOne('/api/document/AuditEvent/event-a').flush({ name: 'event-a', action: 'custom.review' });
    await Promise.resolve();
    const refresh = fixture.componentInstance.refresh();
    http.expectOne('/api/document/AuditEvent/event-a').flush({}, { status: 403, statusText: 'Forbidden' });
    await refresh;
    fixture.detectChanges();
    expect(fixture.componentInstance.record()).toBeNull();
    expect(fixture.nativeElement.textContent).toContain('do not have access');
    http.verify();
    fixture.destroy();
  });
});
