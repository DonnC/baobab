export const DIAGNOSTIC_TEXT_LIMIT = 64 * 1024;

/** Bounded, plain text diagnostics for jobs and logs; never render stored content as HTML. */
export function diagnosticText(value: unknown): {text: string; truncated: boolean} {
  let text = typeof value === 'string' ? value : value == null ? '' : JSON.stringify(value, null, 2);
  if (text.length <= DIAGNOSTIC_TEXT_LIMIT && /^[\s]*[\[{]/.test(text)) {
    try { text = JSON.stringify(JSON.parse(text), null, 2); } catch { /* Preserve non-JSON diagnostics. */ }
  }
  return {text: text.slice(0, DIAGNOSTIC_TEXT_LIMIT), truncated: text.length > DIAGNOSTIC_TEXT_LIMIT};
}
