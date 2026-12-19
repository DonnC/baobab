import { readonlyDatetimeLocal } from './datetime-display.helper';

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
