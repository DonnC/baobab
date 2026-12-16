import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { Tick, fakeTime, loaded as loadedPage } from '../../../testing/time';
import { RouterTestingHarness } from '@angular/router/testing';
import { ActivatedRoute, convertToParamMap, provideRouter } from '@angular/router';
import { of } from 'rxjs';

import { BaobabLinkDataSourceService } from '../document-view/baobab-link-data-source.service';
import { TimelineComponent } from './timeline.component';
import { TimelineStep, lanes, matches, says } from './timeline.model';

const step = (name: string, at: string, more: Partial<TimelineStep> = {}): TimelineStep => ({
  name, at: `2026-12-16T${at}Z`, action: 'document.updated', category: 'DOCUMENT', outcome: 'COMPLETED', actor: 'amy@example.com',
  documentType: 'Task', documentId: 't1', documentName: 'TSK-1', session: 's1', details: {}, changes: [], ...more
});

const STEPS = [
  step('a', '09:00:00', { action: 'auth.login', documentType: null, documentId: null, documentName: null }),
  step('b', '09:01:00', { changes: [{ field: 'status', label: 'Status', before: 'Open', after: 'Done' }] }),
  step('c', '09:02:00', { action: 'loan.refused', label: 'Over the limit', outcome: 'DENIED', code: 'LOAN-10', details: { amount: 12000 } }),
  step('d', '21:00:00', { action: 'document.viewed', documentId: 't2', documentName: 'TSK-2', session: 's2' })
];

describe('Timeline', () => {
  function open(query: Record<string, string>) {
    TestBed.configureTestingModule({
      providers: [provideRouter([]), provideHttpClient(), provideHttpClientTesting(),
        { provide: BaobabLinkDataSourceService, useValue: { findRecords: async () => [] } },
        { provide: ActivatedRoute, useValue: { queryParamMap: of(convertToParamMap(query)) } }]
    });
    const fixture = TestBed.createComponent(TimelineComponent);
    fixture.detectChanges();
    return { fixture, page: fixture.nativeElement as HTMLElement, http: TestBed.inject(HttpTestingController) };
  }

  async function loaded(tick: Tick, query: Record<string, string>) {
    const context = open(query);
    const request = context.http.expectOne(item => item.url === '/api/activity/timeline');
    request.flush({ from: '', to: '', more: false, steps: STEPS,
      sessions: [{ id: 's1', actor: 'amy@example.com', from: STEPS[0].at, to: STEPS[2].at, estimated: false },
        { id: 's2', actor: 'amy@example.com', from: STEPS[3].at, to: STEPS[3].at, estimated: true }] });
    await tick();
    context.fixture.detectChanges();
    return { ...context, request };
  }

  it('starts at the event it was opened from and shows what changed', fakeTime(async tick => {
    const { page, request } = await loaded(tick, { person: 'amy@example.com', from: '2026-12-16T08:00:00Z', to: '2026-12-16T22:00:00Z', at: 'b' });
    expect(request.request.params.get('person')).toBe('amy@example.com');
    expect(request.request.params.get('from')).toBe('2026-12-16T08:00:00Z');
    expect(page.querySelector('article')?.textContent).toContain('Open');
    expect(page.querySelector('article')?.textContent).toContain('Done');
    expect(page.querySelector('[aria-current=step]')?.textContent).toContain('Changed');
  }));

  it('plays to the end, then stops', fakeTime(async tick => {
    const { fixture, page } = await loaded(tick, { person: 'amy@example.com' });
    page.querySelector<HTMLButtonElement>('button[aria-label=Play]')!.click();
    await tick(1500);
    fixture.detectChanges();
    expect(fixture.componentInstance.index()).toBe(1);
    await tick(1500 * 4);
    expect(fixture.componentInstance.index()).toBe(3);
    expect(fixture.componentInstance.playing()).toBe(false);
  }));

  it('keeps to one kind of step or one session', fakeTime(async tick => {
    const { fixture, page } = await loaded(tick, { type: 'Task', id: 't1' });
    fixture.componentInstance.filter.set('denied');
    fixture.detectChanges();
    expect(page.querySelectorAll('ol li').length).toBe(1);
    expect(page.querySelector('article')?.textContent).toContain('12000');
    fixture.componentInstance.filter.set('failed');
    fixture.detectChanges();
    expect(page.textContent).toContain('No steps like this');
    fixture.componentInstance.filter.set('all');
    fixture.componentInstance.session.set('s2');
    expect(fixture.componentInstance.steps().map(entry => entry.name)).toEqual(['d']);
  }));

  it('asks for nothing until a person or record is chosen, and says when access is missing', fakeTime(async tick => {
    const { fixture, http } = open({});
    http.expectNone(() => true);
    fixture.componentInstance.person.set('amy@example.com');
    fixture.componentInstance.load();
    fixture.detectChanges();
    http.expectOne(item => item.url === '/api/activity/timeline').flush({}, { status: 403, statusText: 'Forbidden' });
    await tick();
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('[role=alert]').textContent).toContain('do not have access');
  }));

  it('asks again when Show is pressed for the same question', async () => {
    TestBed.configureTestingModule({
      providers: [provideRouter([{ path: 'timeline', component: TimelineComponent }]), provideHttpClient(), provideHttpClientTesting(),
        { provide: BaobabLinkDataSourceService, useValue: { findRecords: async () => [] } }]
    });
    const router = await RouterTestingHarness.create('/timeline?person=amy@example.com&hours=24');
    const http = TestBed.inject(HttpTestingController);
    const answer = () => http.expectOne(item => item.url === '/api/activity/timeline').flush({ from: '', to: '', more: false, steps: [], sessions: [] });
    answer();
    await loadedPage(router.fixture);
    router.routeNativeElement!.querySelector<HTMLButtonElement>('button[type=submit]')!.click();
    await new Promise(resolve => setTimeout(resolve));
    router.detectChanges();
    answer();
  });

  it('gives each record a lane and shortens long breaks', () => {
    const rows = lanes(STEPS);
    expect(rows.map(lane => lane.label)).toEqual(['Account and other', 'Task · TSK-1', 'Task · TSK-2']);
    expect(Math.round(rows[1].dots[0].left)).toBe(14); // one of seven minutes: the twelve hours count as five
    expect(rows[2].dots[0].left).toBe(100);
  });

  it('puts steps in words', () => {
    expect(STEPS.map(says)).toEqual(['Signed in', 'Changed', 'Over the limit', 'Opened']);
    expect(says(step('x', '10:00:00', { action: 'loan.submitted' }))).toBe('Loan submitted');
    expect(says(step('x', '10:00:00', { action: 'http.request', method: 'PUT' }))).toBe('Tried to change');
    expect(matches(step('x', '10:00:00', { action: 'document.created' }), 'changes')).toBe(true);
  });
});
