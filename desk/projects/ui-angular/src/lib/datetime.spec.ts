import { TestBed } from '@angular/core/testing';
import { provideZonelessChangeDetection } from '@angular/core';
import { OverlayContainer } from '@angular/cdk/overlay';
import { BehaviorSubject } from 'rxjs';
import { BbDatetime } from './datetime.js';
import { DatetimeClock } from './datetime-clock.js';

describe('Datetime', () => {
  let ticks: BehaviorSubject<number>;
  beforeEach(() => {
    ticks = new BehaviorSubject(Date.parse('2026-10-03T15:42:19Z'));
    TestBed.configureTestingModule({ imports: [BbDatetime], providers: [provideZonelessChangeDetection(),
      { provide: DatetimeClock, useValue: { ticks } }] });
  });
  it('updates relative text while preserving the exact datetime and opens an accessible popup on focus', async () => {
    const fixture = TestBed.createComponent(BbDatetime);
    fixture.componentRef.setInput('value', '2026-10-03T15:42:19.355277200Z');
    await fixture.whenStable();
    const time = fixture.nativeElement.querySelector('time') as HTMLElement;
    expect(time.textContent).toBe('Now');
    expect(time.getAttribute('datetime')).toBe('2026-10-03T15:42:19.355Z');
    ticks.next(Date.parse('2026-10-03T15:42:30Z'));
    await fixture.whenStable();
    expect(time.textContent).toBe('10s ago');
    time.dispatchEvent(new FocusEvent('focus'));
    await fixture.whenStable();
    const popup = TestBed.inject(OverlayContainer).getContainerElement().querySelector('[role=tooltip]')!;
    expect(popup.textContent).toContain('03 Oct 2026');
    expect(popup.textContent).toContain('GMT');
    expect(time.getAttribute('aria-describedby')).toBe(popup.id);
    time.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }));
    await fixture.whenStable();
    expect(TestBed.inject(OverlayContainer).getContainerElement().querySelector('[role=tooltip]')).toBeNull();
    fixture.destroy();
  });
  it('opens the same popup on hover and does not create fake datetime elements for placeholders', async () => {
    const fixture = TestBed.createComponent(BbDatetime);
    fixture.componentRef.setInput('value', '2026-10-03T15:42:19Z');
    await fixture.whenStable();
    fixture.nativeElement.querySelector('time').dispatchEvent(new MouseEvent('mouseenter'));
    await fixture.whenStable();
    expect(TestBed.inject(OverlayContainer).getContainerElement().querySelector('[role=tooltip]')).not.toBeNull();
    fixture.componentRef.setInput('value', 'Not yet created');
    await fixture.whenStable();
    expect(fixture.nativeElement.querySelector('time')).toBeNull();
    expect(fixture.nativeElement.textContent).toContain('Not yet created');
    fixture.destroy();
  });
});
