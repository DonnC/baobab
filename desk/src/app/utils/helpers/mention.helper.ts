/** A person or record named in a text, stored in it as `@[User:<id>|Ana Moyo]`. */
export interface Mention {
  type: string;
  id: string;
  label: string;
}

export type MentionSegment = string | Mention;

const MENTION = /@\[([A-Za-z][A-Za-z0-9_]{0,99}):([0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12})\|([^\]|\r\n]{1,140})]/g;
/** What follows an `@` that starts a word, up to the caret. */
const QUERY = /(?:^|[\s(])@([^@\n]{0,60})$/;

export const PERSON = 'User';

/** A label as the server accepts it: none of the characters a mention is written with. */
export const mentionLabel = (label: string): string => label.replace(/[[\]|\s]+/g, ' ').trim().slice(0, 140).trim();

export const writeMention = (mention: Mention): string => `@[${mention.type}:${mention.id}|${mention.label}]`;

/** The text split into plain parts and mentions, in order. */
export function readMentions(text: string): MentionSegment[] {
  const parts: MentionSegment[] = [];
  let from = 0;
  for (const match of text.matchAll(MENTION)) {
    if (match.index > from) parts.push(text.slice(from, match.index));
    parts.push({ type: match[1], id: match[2], label: match[3] });
    from = match.index + match[0].length;
  }
  if (from < text.length) parts.push(text.slice(from));
  return parts;
}

/** What is being searched at the caret, or null when no mention is being typed. */
export function mentionQuery(text: string, caret: number, chosen: Mention[]): string | null {
  const query = QUERY.exec(text.slice(0, caret))?.[1];
  return query === undefined || chosen.some(mention => query.startsWith(mention.label)) ? null : query;
}

/** Replaces what is typed after the last `@` before the caret with `@label ` and returns where the caret goes. */
export function insertAtMention(text: string, caret: number, label: string, after = ' '): { text: string; caret: number } {
  const start = text.lastIndexOf('@', caret - 1);
  const head = `${text.slice(0, start)}@${label}${after}`;
  return { text: head + text.slice(caret).replace(after === ' ' ? /^ / : /^$/, ''), caret: head.length };
}

/** The typed text with each `@label` still in it as a stored mention. Longer labels first, so "Ana Moyo" wins over "Ana". */
export function storeMentions(text: string, chosen: Mention[]): string {
  const byLabel = new Map(chosen.map(mention => [mention.label, mention]));
  const labels = [...byLabel.keys()].sort((left, right) => right.length - left.length)
    .map(label => label.replace(/[.*+?^${}()|[\]\\]/g, '\\$&'));
  if (!labels.length) return text;
  return text.replace(new RegExp(`@(${labels.join('|')})(?![\\p{L}\\p{N}_])`, 'gu'), (_, label: string) => writeMention(byLabel.get(label)!));
}
