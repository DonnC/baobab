/** Native datetime-local display for locked forms only; retain the original value for persistence. */
export function readonlyDatetimeLocal(value: unknown): unknown {
  if (typeof value !== 'string' || !/[T ].*(Z|[+-]\d{2}:\d{2})$/i.test(value)) return value;
  const date = new Date(value);
  if (!Number.isFinite(date.getTime())) return value;
  const pad = (part: number) => String(part).padStart(2, '0');
  return `${date.getFullYear()}-${pad(date.getMonth()+1)}-${pad(date.getDate())}T${pad(date.getHours())}:${pad(date.getMinutes())}:${pad(date.getSeconds())}`;
}
