/** Read-only event timestamps. Preserve raw API values; never feed display labels back into persistence. */
export interface DatetimeDisplay {
  label: string;
  full: string;
  iso: string | null;
}

const relative = new Intl.RelativeTimeFormat('en-GB', { numeric: 'always' });
const formatters = new Map<string, Intl.DateTimeFormat>();

export function datetimeDisplay(value: unknown, now = Date.now(), timeZone?: string): DatetimeDisplay {
  // Do not guess a timestamp from placeholders, arbitrary strings or calendar-only business dates.
  const source = typeof value === 'string' ? value.trim() : value;
  const normalized = typeof source === 'string'
    ? source.replace(/(\.\d{3})\d+(?=Z|[+-]\d{2}:?\d{2}$)/, '$1') : source;
  const date = source instanceof Date ? new Date(source.getTime())
    : typeof source === 'number' ? new Date(source)
    : typeof normalized === 'string' && /^\d{4}-\d{2}-\d{2}T/.test(normalized) ? new Date(normalized)
    : null;
  if (!date || !Number.isFinite(date.getTime())) {
    const label = source === 'Not yet created' ? 'Not yet created' : 'Unknown date';
    return { label, full: '', iso: null };
  }

  const key = timeZone ?? 'local';
  if (!formatters.has(key)) {
    formatters.set(key, new Intl.DateTimeFormat('en-GB', {
      day: '2-digit', month: 'short', year: 'numeric', hour: '2-digit', minute: '2-digit',
      second: '2-digit', hourCycle: 'h23', timeZoneName: 'shortOffset', ...(timeZone ? { timeZone } : {})
    }));
  }
  const seconds = (date.getTime() - now) / 1000;
  const magnitude = Math.abs(seconds);
  let label = 'Now';
  if (magnitude >= 10 && magnitude < 60) {
    const count = Math.floor(magnitude);
    label = seconds < 0 ? `${count}s ago` : `in ${count}s`;
  } else if (magnitude >= 60) {
    // Months/years describe elapsed duration, not calendar-boundary counts.
    const units: Array<[Intl.RelativeTimeFormatUnit, number]> = [
      ['year', 31557600], ['month', 2629800], ['week', 604800], ['day', 86400], ['hour', 3600], ['minute', 60]
    ];
    const [unit, duration] = units.find(([, duration]) => magnitude >= duration)!;
    label = relative.format(Math.sign(seconds) * Math.floor(magnitude / duration), unit);
  }
  // Browser ICU versions differ between GMT and GMT+0 for the same zero offset.
  const full = formatters.get(key)!.format(date).replace(/GMT[+-]0(?::00)?$/, 'GMT');
  return { label, full, iso: date.toISOString() };
}

/** Native datetime-local display for locked forms only; retain the original value for persistence. */
export function readonlyDatetimeLocal(value: unknown): unknown {
  if (typeof value !== 'string' || !/[T ].*(Z|[+-]\d{2}:\d{2})$/i.test(value)) return value;
  const date = new Date(value);
  if (!Number.isFinite(date.getTime())) return value;
  const pad = (part: number) => String(part).padStart(2, '0');
  return `${date.getFullYear()}-${pad(date.getMonth()+1)}-${pad(date.getDate())}T${pad(date.getHours())}:${pad(date.getMinutes())}:${pad(date.getSeconds())}`;
}
