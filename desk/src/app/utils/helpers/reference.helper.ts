/** Same rule as the server's BaobabReference: found alone or inside a pasted message, written the standard way. */
const RUN = /\b(REQ|JOB)[- ]?(\d{6})[- ]?([0-9A-Z]{8})\b/;
const FAILURE = /\bISS[- ]?([0-9A-F]{8})\b/;

export function findReference(text: string): string | null {
  const upper = text.toUpperCase();
  const run = RUN.exec(upper);
  if (run) return `${run[1]}-${run[2]}-${run[3].replaceAll('O', '0').replace(/[IL]/g, '1')}`;
  const failure = FAILURE.exec(upper);
  return failure ? `ISS-${failure[1]}` : null;
}

/** The failure's own reference, from the fingerprint its log entries share. */
export function issueReference(fingerprint: unknown): string {
  return typeof fingerprint === 'string' && fingerprint ? `ISS-${fingerprint.slice(0, 8).toUpperCase()}` : '';
}

/** An error code such as `ERR-RES-007`, typed alone. */
export function findErrorCode(text: string): string | null {
  return /^\s*(ERR-[A-Z0-9]+(?:-[A-Z0-9_]+)*)\s*$/i.exec(text)?.[1].toUpperCase() ?? null;
}
