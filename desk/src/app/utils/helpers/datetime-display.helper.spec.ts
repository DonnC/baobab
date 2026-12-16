import { datetimeDisplay, readonlyDatetimeLocal } from './datetime-display.helper';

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
    for (const value of [null, undefined, '', 'invalid', '2026-10-03', new Date(NaN)]) {
      expect(datetimeDisplay(value, now)).toEqual({ label: 'Unknown date', full: '', iso: null });
    }
    expect(datetimeDisplay('Not yet created', now).label).toBe('Not yet created');
    expect(datetimeDisplay(0, now).iso).toBe('1970-01-01T00:00:00.000Z');
  });
});

describe('Read-only native date controls', () => {
  it('shows zoned instants in local time without mutating raw values', () => {
    const raw = '2026-12-07T08:42:19.355277Z';
    const date = new Date(raw), pad = (value: number) => String(value).padStart(2, '0');
    expect(readonlyDatetimeLocal(raw)).toBe(`${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}T${pad(date.getHours())}:${pad(date.getMinutes())}:${pad(date.getSeconds())}`);
    expect(raw).toBe('2026-12-07T08:42:19.355277Z');
  });
  it('preserves local dates, empty and invalid inputs', () => {
    for (const raw of ['2026-12-07T08:00', '2026-12-07', 'invalid', null])
      expect(readonlyDatetimeLocal(raw)).toBe(raw);
  });
});
