/** Same rule as the server's BaobabReference: found alone or inside a pasted message, written the standard way. */
const MOMENT = /(?<![0-9A-Z-])(?=[A-Z]*[0-9])(?=[0-9]*[A-Z])[0-9A-Z]{6}(?![0-9A-Z-])/;
const FAILURE = /\bISS[- ]?([0-9A-F]{8})\b/;

export function findReference(text: string): string | null {
  const upper = text.toUpperCase();
  const failure = FAILURE.exec(upper);
  if (failure) return `ISS-${failure[1]}`;
  return MOMENT.exec(upper)?.[0].replaceAll('O', '0').replace(/[IL]/g, '1') ?? null;
}

/** The failure's own reference, from the fingerprint its log entries share. */
export function issueReference(fingerprint: unknown): string {
  return typeof fingerprint === 'string' && fingerprint ? `ISS-${fingerprint.slice(0, 8).toUpperCase()}` : '';
}

/** An error code such as `BB-32`, typed alone. */
export function findErrorCode(text: string): string | null {
  return /^\s*([A-Z]{2,6}-\d{2})\s*$/i.exec(text)?.[1].toUpperCase() ?? null;
}
