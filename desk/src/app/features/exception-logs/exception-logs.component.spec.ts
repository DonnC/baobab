import { TestBed } from '@angular/core/testing';
import { fakeTime } from '../../../testing/time';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ActivatedRoute, convertToParamMap, provideRouter } from '@angular/router';
import { BehaviorSubject } from 'rxjs';
import { ExceptionLogsComponent } from './exception-logs.component';
import { OverlayManagerService } from '../../shared/ui/dialog/overlay-manager.service';
import { diagnosticText, DIAGNOSTIC_TEXT_LIMIT } from '../../utils/helpers/diagnostic-text.helper';

describe('Exception Log workspace', () => {
  function setup(name = '', query: Record<string, string> = {}) {
    const params = new BehaviorSubject(convertToParamMap(name ? { name } : {}));
    TestBed.configureTestingModule({ imports: [ExceptionLogsComponent], providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([]),
        { provide: OverlayManagerService, useValue: { showSuccess: vi.fn(), showError: vi.fn() } },
        { provide: ActivatedRoute, useValue: { paramMap: params, queryParamMap: new BehaviorSubject(convertToParamMap(query)) } }] });
    return { fixture: TestBed.createComponent(ExceptionLogsComponent), http: TestBed.inject(HttpTestingController), params };
  }
  it('requests only summary fields with server filtering and pagination', async () => {
    const { fixture, http } = setup('', { page: '2', source: 'custom-source', level: 'WARN', repeated: '1', q: 'request-123', field: 'request_id' });
    const request = http.expectOne(request => request.url === '/api/document/ExceptionLog');
    expect(request.request.params.get('offset')).toBe('25');
    expect(request.request.params.get('limit')).toBe('25');
    expect(request.request.params.get('fields')).not.toContain('stack_trace');
    expect(JSON.parse(request.request.params.get('filters')!)).toEqual([['level', '=', 'WARN'], ['source', '=', 'custom-source'], ['request_id', 'like', '%request-123%'], ['occurrences', '>', '1']]);
    request.flush([{ name: 'ex-1', title: 'Failure', level: 'WARN', source: 'custom-source', occurrences: 4 }], { headers: { 'X-Total-Count': '40' } });
    await Promise.resolve();
    await Promise.resolve();
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('26–26 of 40');
    http.verify();
    fixture.destroy();
  });
  it('shows escaped diagnostics and keeps original capture separate from latest correlation', async () => {
    const { fixture, http } = setup('ex-1');
    http.expectOne('/api/document/ExceptionLog/ex-1').flush({ name: 'ex-1', title: 'Failure', level: 'ERROR', source: 'job', root_cause: 'Broken record', request_id: 'latest-request', client_ip: '127.0.0.1', snapshot: '{"captured":"original"}', stack_trace: '<script>alert(1)</script>' });
    await Promise.resolve();
    await Promise.resolve();
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Latest occurrence correlation');
    expect(fixture.nativeElement.textContent).toContain('Original captured context');
    expect(fixture.nativeElement.textContent).toContain('<script>alert(1)</script>');
    expect(fixture.nativeElement.querySelector('script, input, textarea')).toBeNull();
    http.verify();
    fixture.destroy();
  });
  it('uses manual refresh with no periodic API calls', fakeTime(async (tick) => {
    const { fixture, http } = setup('manual');
    http.expectOne('/api/document/ExceptionLog/manual').flush({ name: 'manual', title: 'Failure', source: 'job', level: 'ERROR' });
    await tick();
    fixture.detectChanges();
    await tick(10000);
    http.expectNone(request => request.url.startsWith('/api/document/ExceptionLog'));
    expect(fixture.nativeElement.textContent).not.toContain('Auto-refresh');
    http.verify();
    fixture.destroy();
  }));
  it('clears a previous record when access is refused after navigation', async () => {
    const { fixture, http, params } = setup('first');
    http.expectOne('/api/document/ExceptionLog/first').flush({ name: 'first', title: 'Initial', level: 'ERROR' });
    await Promise.resolve();
    params.next(convertToParamMap({ name: 'private' }));
    http.expectOne('/api/document/ExceptionLog/private').flush({}, { status: 403, statusText: 'Forbidden' });
    await Promise.resolve();
    await Promise.resolve();
    fixture.detectChanges();
    expect(fixture.componentInstance.record()).toBeNull();
    expect(fixture.nativeElement.textContent).toContain('do not have access');
    http.verify();
    fixture.destroy();
  });
  it('bounds diagnostic rendering before parsing oversized JSON', () => {
    const result = diagnosticText('{"payload":"' + 'x'.repeat(DIAGNOSTIC_TEXT_LIMIT) + '"}');
    expect(result.truncated).toBe(true);
    expect(result.text.length).toBe(DIAGNOSTIC_TEXT_LIMIT);
  });
});
