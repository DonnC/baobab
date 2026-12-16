import { TestBed } from '@angular/core/testing';
import { fakeTime } from '../../../testing/time';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ActivatedRoute, convertToParamMap, provideRouter } from '@angular/router';
import { BehaviorSubject } from 'rxjs';
import { SystemMetricsComponent } from './system-metrics.component';

describe('Metrics workspace', () => {
  function setup(name = '', query: Record<string, string> = {}) {
    const params = new BehaviorSubject(convertToParamMap(name ? {name} : {}));
    TestBed.configureTestingModule({imports: [SystemMetricsComponent], providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([]),
      {provide: ActivatedRoute, useValue: {paramMap: params, queryParamMap: new BehaviorSubject(convertToParamMap(query))}}]});
    return {fixture: TestBed.createComponent(SystemMetricsComponent), http: TestBed.inject(HttpTestingController), params};
  }
  it('filters, sorts and pages bounded summary reads on the server', async () => {
    const {fixture, http} = setup('', {q: 'save', instance: 'node-b', tags: 'documentType=Task', sort: 'average_ms', page: '2'});
    const request = http.expectOne(request => request.url === '/api/document/SystemMetric');
    expect(request.request.params.get('offset')).toBe('25');
    expect(request.request.params.get('limit')).toBe('25');
    expect(request.request.params.get('order_by')).toBe('average_ms');
    // Metric rows are small, and tags are stored as JSON, which summary field lists leave out: whole rows are listed.
    expect(request.request.params.get('fields')).toBeNull();
    expect(JSON.parse(request.request.params.get('filters')!)).toEqual([['metric','like','%save%'],['instance','=','node-b'],['tags','like','%documentType=Task%']]);
    request.flush([{name: 'metric-a', metric: 'baobab.document.save', count: 1234, average_ms: 12.34, max_ms: 83}], {headers: {'X-Total-Count': '40'}});
    await Promise.resolve(); await Promise.resolve(); fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('26–26 of 40 series');
    expect(fixture.nativeElement.textContent).toContain('1,234');
    http.verify(); fixture.destroy();
  });
  it('renders read-only snapshot details, units, zero and escaped tags', async () => {
    const {fixture, http} = setup('metric-a');
    http.expectOne('/api/document/SystemMetric/metric-a').flush({name: 'metric-a', metric: 'baobab.request', count: 0, average_ms: 0, max_ms: 0, instance: 'node-a', tags: '<script>alert(1)</script>', since: '2026-12-06T12:00:00Z'});
    await Promise.resolve(); await Promise.resolve(); fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('<script>alert(1)</script>');
    expect(fixture.nativeElement.textContent).toContain('Counting since');
    expect(fixture.nativeElement.querySelector('script, input, textarea, select')).toBeNull();
    expect(fixture.componentInstance.amount(fixture.componentInstance.record()!, 'count')).toBe(0);
    expect(fixture.nativeElement.querySelector('a[aria-label="Default document view"]').getAttribute('href')).toContain('/desk/documents/SystemMetric/metric-a');
    http.verify(); fixture.destroy();
  });
  it('keeps absent numbers distinct from zero and refreshes only on request', fakeTime(async tick => {
    const {fixture, http} = setup('manual');
    http.expectOne('/api/document/SystemMetric/manual').flush({name: 'manual', metric: 'counter', count: null});
    await tick(); fixture.detectChanges(); await tick(10000);
    expect(fixture.componentInstance.amount(fixture.componentInstance.record()!, 'count')).toBeNull();
    http.expectNone(request => request.url.startsWith('/api/document/SystemMetric'));
    fixture.nativeElement.querySelector('button[aria-label="Refresh metrics"]').click();
    http.expectOne('/api/document/SystemMetric/manual').flush({name: 'manual', metric: 'counter', count: 5});
    await tick(); expect(fixture.componentInstance.record()!['count']).toBe(5);
    http.verify(); fixture.destroy();
  }));
  it('clears stale data when access is denied after navigation', async () => {
    const {fixture, http, params} = setup('first');
    http.expectOne('/api/document/SystemMetric/first').flush({name: 'first', metric: 'visible'});
    await Promise.resolve(); params.next(convertToParamMap({name: 'private'}));
    http.expectOne('/api/document/SystemMetric/private').flush({}, {status: 403, statusText: 'Forbidden'});
    await Promise.resolve(); await Promise.resolve(); fixture.detectChanges();
    expect(fixture.componentInstance.record()).toBeNull();
    expect(fixture.nativeElement.textContent).toContain('do not have access');
    http.verify(); fixture.destroy();
  });
});
