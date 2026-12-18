/** How a status reads at a glance. The last four have no meaning; they keep unknown values apart. */
export type StatusTone = 'success' | 'warning' | 'danger' | 'info' | 'neutral' | 'violet' | 'teal' | 'pink' | 'sky';

const KEYWORDS: Array<[Exclude<StatusTone, 'violet' | 'teal' | 'pink' | 'sky'>, RegExp]> = [
  ['danger', /\b(fail(ed|ure)?|errors?|reject(ed)?|cancel(l?ed)?|void(ed)?|expired|overdue|lost|blocked|disabled|declined|refused|false|no)\b/i],
  ['warning', /\b(pending|draft|review|waiting|on hold|hold|requested|planning|queued|todo|to do|new|in progress|partial(ly)?|awaiting|unpaid|dev mode)\b/i],
  ['success', /\b(done|complete(d)?|approved|success(ful)?|active|resolved|received|delivered|paid|submitted|enabled|accepted|acknowledged|verified|yes|true)\b/i],
  ['info', /\b(open|dispatched|in transit|sent|scheduled|running|processing|issued|assigned|started)\b/i],
  ['neutral', /\b(closed|archived|inactive|none|n\/a|unknown)\b/i]
];

const SPARE_TONES: StatusTone[] = ['violet', 'teal', 'pink', 'sky'];

/** The tone for a status value: by its meaning when it has a familiar word, else a stable colour of its own. */
export const statusTone = (value: string | null | undefined): StatusTone => {
  const text = (value ?? '').trim();
  if (!text) {
    return 'neutral';
  }
  for (const [tone, pattern] of KEYWORDS) {
    if (pattern.test(text)) {
      return tone;
    }
  }
  let hash = 0;
  for (const character of text.toLowerCase()) {
    hash = (hash * 31 + character.charCodeAt(0)) >>> 0;
  }
  return SPARE_TONES[hash % SPARE_TONES.length];
};
