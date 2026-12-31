import { TestBed } from '@angular/core/testing';
import { Subject } from 'rxjs';
import { PROGRESS_CATEGORY, RealtimeService } from '../../../core/realtime/realtime.service';
import { WorkProgressComponent } from './work-progress.component';
import { amount, readProgress } from './work-progress';

describe('WorkProgressComponent', () => {
  const events = new Subject<{ category: string; payload: Record<string, unknown> }>();

  beforeEach(() => {
    TestBed.configureTestingModule({
      imports: [WorkProgressComponent],
      providers: [{ provide: RealtimeService, useValue: { documentEvents$: events.asObservable() } }],
    });
  });

  it('shows running work from progress messages and drops it a while after it finishes', () => {
    vi.useFakeTimers();
    const fixture = TestBed.createComponent(WorkProgressComponent);
    const component = fixture.componentInstance;
    events.next({ category: PROGRESS_CATEGORY, payload: { key: 'import:1', state: 'RUNNING', done: 120, total: 400, percent: 30, message: 'Importing Task rows' } });
    events.next({ category: 'presence', payload: { key: 'ignored', state: 'RUNNING' } });
    expect(component.running()).toBe(1);
    expect(component.items()[0].message).toBe('Importing Task rows');

    events.next({ category: PROGRESS_CATEGORY, payload: { key: 'import:1', state: 'DONE', done: 400, total: 400, percent: 100, message: 'Import completed' } });
    expect(component.running()).toBe(0);
    expect(component.items().length).toBe(1);
    vi.advanceTimersByTime(9000);
    expect(component.items().length).toBe(0);
    vi.useRealTimers();
  });

  it('keeps stopped work until dismissed', () => {
    const fixture = TestBed.createComponent(WorkProgressComponent);
    const component = fixture.componentInstance;
    events.next({ category: PROGRESS_CATEGORY, payload: { key: 'export:9', state: 'FAILED', message: 'The export stopped' } });
    expect(component.failed()).toBe(true);
    component.dismiss('export:9');
    expect(component.items().length).toBe(0);
  });

  it('formats amounts with or without a known total', () => {
    expect(amount(readProgress({ key: 'a', state: 'RUNNING', done: 1200, total: 5000, percent: 24 })!)).toBe(`${(1200).toLocaleString()} of ${(5000).toLocaleString()}`);
    expect(amount(readProgress({ key: 'a', state: 'RUNNING', done: 12000, total: -1, percent: -1 })!)).toBe(`${(12000).toLocaleString()} so far`);
    expect(readProgress({ key: 'a', state: 'ODD' })).toBeNull();
  });
});
