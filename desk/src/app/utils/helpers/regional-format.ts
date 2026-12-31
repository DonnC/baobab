import { formatDate } from '@angular/common';

/** How the workspace writes dates and numbers (System Settings → Regional), as GET /api/system/settings gives it. */
export interface RegionalFormat {
  /** An IANA zone such as Africa/Harare; empty until the settings load, which means the browser's own zone. */
  timeZone: string;
  /** Patterns shared with the server: d MMM yyyy, dd/MM/yyyy, …; HH:mm or h:mm a. */
  datePattern: string;
  timePattern: string;
  /** 1,234.56, 1.234,56, 1 234,56 or 1'234.56. */
  numberFormat: string;
  currencyPrecision: number;
}

export const DEFAULT_REGIONAL_FORMAT: RegionalFormat = {
  timeZone: '', datePattern: 'd MMM yyyy', timePattern: 'HH:mm', numberFormat: '1,234.56', currencyPrecision: 2
};

let current: RegionalFormat = DEFAULT_REGIONAL_FORMAT;

/** Set by the workspace settings service when the settings load or change. */
export const setRegionalFormat = (format: RegionalFormat): void => { current = format; };
export const regionalFormat = (): RegionalFormat => current;

const SEPARATORS: Record<string, [string, string]> = {
  '1,234.56': [',', '.'], '1.234,56': ['.', ','], '1 234,56': ['\u00a0', ','], "1'234.56": ["'", '.']
};

/** A calendar date such as 2026-01-15, written in the workspace's date format. It has no time, so no time zone. */
export const formatDay = (value: string | Date): string => {
  const date = typeof value === 'string' && /^\d{4}-\d{2}-\d{2}/.test(value) ? new Date(`${value.slice(0, 10)}T00:00:00Z`) : new Date(value);
  return Number.isFinite(date.getTime()) ? formatDate(date, current.datePattern, 'en-GB', typeof value === 'string' ? 'UTC' : undefined) : String(value);
};

/** A moment, written in the workspace's date and time formats and time zone. */
export const formatMoment = (value: string | number | Date): string => {
  const date = new Date(value);
  if (!Number.isFinite(date.getTime())) return String(value);
  return formatDate(date, `${current.datePattern} ${current.timePattern}`, 'en-GB', offsetIn(date, current.timeZone));
};

/**
 * A number with the workspace's separators. {@code places} fixes the decimals (currency); without it the value keeps
 * the decimals it has.
 */
export const formatNumber = (value: number | string, places?: number): string => {
  const number = typeof value === 'number' ? value : Number(String(value).trim());
  if (!Number.isFinite(number)) return String(value);
  const decimals = places ?? Math.min(10, (String(value).split('.')[1] ?? '').length);
  const written = number.toLocaleString('en-US', { minimumFractionDigits: decimals, maximumFractionDigits: decimals });
  const [group, decimal] = SEPARATORS[current.numberFormat] ?? SEPARATORS['1,234.56'];
  return written.replace(/[,.]/g, mark => (mark === ',' ? group : decimal));
};

/** The zone's offset at that moment, as Angular's formatDate takes it (+0200); undefined means the browser's zone. */
const offsetIn = (date: Date, timeZone: string): string | undefined => {
  if (!timeZone) return undefined;
  try {
    const name = new Intl.DateTimeFormat('en-US', { timeZone, timeZoneName: 'longOffset' })
      .formatToParts(date).find(part => part.type === 'timeZoneName')?.value ?? 'GMT';
    const match = /GMT([+-])(\d{2}):?(\d{2})?/.exec(name);
    return match ? `${match[1]}${match[2]}${match[3] ?? '00'}` : '+0000';
  } catch {
    return undefined;
  }
};
