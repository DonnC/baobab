import { afterEach, describe, expect, it } from 'vitest';
import { DEFAULT_REGIONAL_FORMAT, formatDay, formatMoment, formatNumber, setRegionalFormat } from './regional-format';

describe('regional format', () => {
  afterEach(() => setRegionalFormat(DEFAULT_REGIONAL_FORMAT));

  it('writes a calendar date in the chosen format without shifting the day', () => {
    setRegionalFormat({ ...DEFAULT_REGIONAL_FORMAT, datePattern: 'dd/MM/yyyy', timeZone: 'Pacific/Kiritimati' });
    expect(formatDay('2026-01-15')).toBe('15/01/2026');
  });

  it('writes a moment in the workspace time zone', () => {
    setRegionalFormat({ ...DEFAULT_REGIONAL_FORMAT, datePattern: 'yyyy-MM-dd', timePattern: 'HH:mm', timeZone: 'Africa/Harare' });
    expect(formatMoment('2026-01-15T22:30:00Z')).toBe('2026-01-16 00:30');
  });

  it('uses the chosen separators and places', () => {
    setRegionalFormat({ ...DEFAULT_REGIONAL_FORMAT, numberFormat: '1.234,56' });
    expect(formatNumber(1234567.5, 2)).toBe('1.234.567,50');
    expect(formatNumber('12.25')).toBe('12,25');
    expect(formatNumber('not a number')).toBe('not a number');
  });
});
