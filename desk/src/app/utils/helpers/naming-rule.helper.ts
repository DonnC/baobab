/** How records get their names, as the server's NamingService reads `autoname`. */
export type NamingKind = 'random' | 'field' | 'series' | 'number';

export function namingKind(rule: string): NamingKind {
  const text = rule.trim().toLowerCase();
  if (!text || text === 'uuid') return 'random';
  if (text.startsWith('field:')) return 'field';
  return text === 'autoincrement' ? 'number' : 'series';
}

/** What the first record would be called today, with `{field}` left as the field's name in pointed brackets. */
export function firstSeriesName(pattern: string, today = new Date()): string {
  const date: Record<string, string> = {
    YYYY: String(today.getUTCFullYear()), YY: String(today.getUTCFullYear()).slice(-2),
    MM: String(today.getUTCMonth() + 1).padStart(2, '0'), DD: String(today.getUTCDate()).padStart(2, '0')
  };
  return pattern.replace(/\{([^{}]*)\}/g, (_, token: string) =>
    date[token] ?? (/^#+$/.test(token) ? '1'.padStart(token.length, '0') : `‹${token}›`));
}

/** What is missing from a rule, or an empty text. */
export function namingProblem(rule: string): string {
  switch (namingKind(rule)) {
    case 'field': return rule.trim().slice('field:'.length).trim() ? '' : 'Name the field to use.';
    case 'series': return /\{[^}]*$/.test(rule) ? 'Close every { with }.' : /\{#+\}/.test(rule) ? '' : 'Add a counter, such as {####}.';
    default: return '';
  }
}
