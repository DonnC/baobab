/** How records get their names, as the server's NamingService reads `autoname`. */
const DATE_TOKENS = ['YYYY', 'YY', 'MM', 'DD'];
/** Columns every document already has. */
const SYSTEM_FIELDS = ['id', 'name', 'tenant_id', 'owner', 'created_at', 'modified_at', 'created_by', 'modified_by', 'docstatus', 'version'];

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

/** The fields a rule takes values from. */
export function namingFields(rule: string): string[] {
  const kind = namingKind(rule);
  if (kind === 'field') return [rule.trim().slice('field:'.length).trim()].filter(Boolean);
  return kind === 'series'
    ? [...rule.matchAll(/\{([^{}]*)\}/g)].map(match => match[1]).filter(token => !DATE_TOKENS.includes(token) && !/^#*$/.test(token))
    : [];
}

/** The same rule with its fields named by `rename`. */
export function renameNamingFields(rule: string, rename: (fieldname: string) => string): string {
  const used = new Set(namingFields(rule));
  if (!used.size) return rule;
  return namingKind(rule) === 'field'
    ? 'field:' + rename([...used][0])
    : rule.replace(/\{([^{}]*)\}/g, (whole, token: string) => used.has(token) ? `{${rename(token)}}` : whole);
}

/** "Branch Name" as a fieldname: `branch_name`. */
export const toFieldname = (text: string): string =>
  text.trim().toLowerCase().replace(/[^a-z0-9]+/g, '_').replace(/^[_0-9]+|_+$/g, '');

/** What is wrong with a rule, or an empty text. `known` is the document's fields, or null while it has none yet. */
export function namingProblem(rule: string, known: string[] | null = null): string {
  const kind = namingKind(rule);
  const used = namingFields(rule);
  if (kind === 'field' && !used.length) return 'Choose the field to use.';
  if (kind === 'series' && /\{[^}]*$/.test(rule)) return 'Close every { with }.';
  if (kind === 'series' && !/\{#+\}/.test(rule)) return 'Add a counter, such as {####}.';
  const bad = used.find(name => known ? !known.includes(name) : !toFieldname(name) || SYSTEM_FIELDS.includes(toFieldname(name)));
  if (!bad) return '';
  return known ? `This document has no field ${bad}.` : `${bad} cannot be a field. Use another name.`;
}
