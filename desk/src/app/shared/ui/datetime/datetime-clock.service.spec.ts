import { TestBed } from '@angular/core/testing';
import { DatetimeClock } from './datetime-clock.service';

describe('Datetime clock', () => {
  it('shares one timer and releases it when the last display unsubscribes', () => {
    TestBed.configureTestingModule({});
    const intervals = spyOn(window, 'setInterval').and.callThrough();
    const clears = spyOn(window, 'clearInterval').and.callThrough();
    const clock = TestBed.inject(DatetimeClock);
    const first = clock.ticks.subscribe();
    const second = clock.ticks.subscribe();
    expect(intervals).toHaveBeenCalledTimes(1);
    first.unsubscribe();
    expect(clears).not.toHaveBeenCalled();
    second.unsubscribe();
    expect(clears).toHaveBeenCalledTimes(1);
    const third = clock.ticks.subscribe();
    expect(intervals).toHaveBeenCalledTimes(2);
    third.unsubscribe();
  });
});
