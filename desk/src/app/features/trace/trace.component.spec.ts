import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { ActivatedRoute, convertToParamMap, provideRouter } from '@angular/router';
import { of } from 'rxjs';

import { TraceComponent } from './trace.component';

describe('Trace', () => {
  function open(ref: string) {
    TestBed.configureTestingModule({
      providers: [provideRouter([]), provideHttpClient(), provideHttpClientTesting(),
        { provide: ActivatedRoute, useValue: { queryParamMap: of(convertToParamMap({ ref })) } }]
    });
    const fixture = TestBed.createComponent(TraceComponent);
    fixture.detectChanges();
    return { fixture, request: TestBed.inject(HttpTestingController).expectOne(item => item.url === '/api/trace') };
  }

  it('shows the exception and activity of a reference', async () => {
    const { fixture, request } = open('7K4M2Q');
    expect(request.request.params.get('reference')).toBe('7K4M2Q');
    request.flush({
      reference: '7K4M2Q',
      exceptions: [{ name: 'ex-1', root_cause: 'The press jammed', issue: 'ISS-9F3A21C7', occurrences: 2 }],
      activity: [{ name: 'ev-1', action: 'http.request', outcome: 'FAILED', request_path: '/api/x', installation: true }]
    });
    await fixture.whenStable();
    fixture.detectChanges();
    const page: HTMLElement = fixture.nativeElement;
    expect(page.textContent).toContain('The press jammed');
    expect(page.textContent).toContain('ISS-9F3A21C7');
    expect(page.querySelector('a[href*="AuditEvent/ev-1"]')?.getAttribute('href')).toContain('scope=installation');
  });

  it('explains an error code, also to someone who may not read the logs', async () => {
    const { fixture, request } = open('BB-32');
    request.flush({ reference: 'BB-32', code: { code: 'BB-32', meaning: 'Someone else changed it.', advice: 'Reload.' }, exceptions: [], activity: [] });
    await fixture.whenStable();
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Someone else changed it.');
    expect(fixture.nativeElement.textContent).not.toContain('Nothing recorded');
  });

  it('says when the reader has no access', async () => {
    const { fixture, request } = open('7K4M2Q');
    request.flush({}, { status: 403, statusText: 'Forbidden' });
    await fixture.whenStable();
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('[role=alert]').textContent).toContain('do not have access');
  });
});
