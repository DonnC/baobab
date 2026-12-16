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
    const { fixture, request } = open('REQ-261216-7K4M2QXP');
    expect(request.request.params.get('reference')).toBe('REQ-261216-7K4M2QXP');
    request.flush({
      reference: 'REQ-261216-7K4M2QXP',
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

  it('says when the reader has no access', async () => {
    const { fixture, request } = open('REQ-261216-7K4M2QXP');
    request.flush({}, { status: 403, statusText: 'Forbidden' });
    await fixture.whenStable();
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('[role=alert]').textContent).toContain('do not have access');
  });
});
