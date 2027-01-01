import { datetimeDisplay } from './datetime-display.js';

describe('Uniform datetime display', () => {
  const now = Date.parse('2026-10-03T15:42:19Z');
  it('uses readable elapsed labels across seconds, minutes, hours, days, weeks, months and years', () => {
    const cases: Array<[
      number,
      string
    ]> = [[0, 'Now'], [9, 'Now'], [10, '10s ago'], [59, '59s ago'],
      [60, '1 minute ago'], [120, '2 minutes ago'], [3600, '1 hour ago'], [172800, '2 days ago'],
      [1209600, '2 weeks ago'], [2629800, '1 month ago'], [31557600, '1 year ago']];
    for (const [seconds, label] of cases) {
      expect(datetimeDisplay(now - seconds * 1000, now, 'UTC').label, String(seconds)).toBe(label);
    }
  });
  it('handles future timestamps without calling them past events', () => {
    expect(datetimeDisplay(now + 10000, now).label).toBe('in 10s');
    expect(datetimeDisplay(now + 172800000, now).label).toBe('in 2 days');
  });
  it('normalizes nanoseconds and offsets and includes the timezone in the full date', () => {
    const result = datetimeDisplay('2026-10-03T17:42:19.355277200+02:00', now, 'UTC');
    expect(result.iso).toBe('2026-10-03T15:42:19.355Z');
    expect(result.full).toBe('03 Oct 2026, 15:42:19 GMT');
    expect(datetimeDisplay(result.iso, now, 'Africa/Harare').full).toBe('03 Oct 2026, 17:42:19 GMT+2');
  });
  it('handles missing and invalid values without displaying raw garbage or guessing civil dates', () => {
    for (const value of ['invalid', '2026-10-03', new Date(NaN)]) {
      expect(datetimeDisplay(value, now)).toEqual({ label: 'Unknown date', full: '', iso: null });
    }
    for (const value of [null, undefined, '']) {
      expect(datetimeDisplay(value, now)).toEqual({ label: '', full: '', iso: null });
    }
    expect(datetimeDisplay('Not yet created', now).label).toBe('Not yet created');
    expect(datetimeDisplay(0, now).iso).toBe('1970-01-01T00:00:00.000Z');
  });
});
