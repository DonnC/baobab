export interface TimelineChange {
  field: string;
  label: string;
  before?: unknown;
  after?: unknown;
}

export interface TimelineStep {
  name: string;
  at: string;
  action: string;
  label?: string | null;
  category: string;
  outcome: string;
  actor: string;
  documentType?: string | null;
  documentId?: string | null;
  documentName?: string | null;
  method?: string | null;
  path?: string | null;
  code?: string | null;
  reference?: string | null;
  session: string;
  clientIp?: string | null;
  details: Record<string, unknown>;
  changes: TimelineChange[];
}

export interface TimelineSession {
  id: string;
  actor: string;
  from: string;
  to: string;
  clientIp?: string | null;
  userAgent?: string | null;
  /** No sign-in was recorded with it; the times decide. */
  estimated: boolean;
}

export interface Timeline {
  from: string;
  to: string;
  sessions: TimelineSession[];
  steps: TimelineStep[];
  more: boolean;
}

export type StepFilter = 'all' | 'changes' | 'denied' | 'failed';

export interface Lane {
  label: string;
  dots: Array<{ index: number; left: number }>;
}

const WORDS: Record<string, string> = {
  'auth.login': 'Signed in',
  'auth.logout': 'Signed out',
  'auth.password.changed': 'Changed their password',
  'document.created': 'Created',
  'document.updated': 'Changed',
  'document.deleted': 'Deleted',
  'document.viewed': 'Opened',
  'document.designed': 'Changed the design',
  'record.shared': 'Shared',
  'record.share.revoked': 'Stopped sharing',
  'file.download': 'Downloaded',
  'file.content': 'Opened file',
  'job.queued': 'Started job',
  'job.completed': 'Job finished',
  'job.failed': 'Job failed',
  'activity.replayed': 'Looked at a timeline'
};

const TRIED: Record<string, string> = { GET: 'open', POST: 'add or run', PUT: 'change', PATCH: 'change', DELETE: 'delete' };

/** A break longer than this is drawn this long, so a night does not push a day's work together. */
const LONGEST_GAP_MS = 5 * 60_000;

export function isChange(step: TimelineStep): boolean {
  return step.changes.length > 0 || ['document.created', 'document.updated', 'document.deleted', 'document.designed'].includes(step.action);
}

export function matches(step: TimelineStep, filter: StepFilter): boolean {
  switch (filter) {
    case 'changes': return isChange(step);
    case 'denied': return step.outcome === 'DENIED';
    case 'failed': return step.outcome === 'FAILED';
    default: return true;
  }
}

/** What happened, in words: an app's own label, a known action, or the action's name. */
export function says(step: TimelineStep): string {
  if (step.label) return step.label;
  if (step.action === 'http.request') return `Tried to ${TRIED[step.method ?? ''] ?? 'do something'}`;
  const known = WORDS[step.action];
  if (known) return known;
  const words = step.action.replace(/[._:-]+/g, ' ').trim();
  return words.charAt(0).toUpperCase() + words.slice(1);
}

export function about(step: TimelineStep): string {
  return [step.documentType, step.documentName ?? step.documentId].filter(Boolean).join(' · ') || (step.path ?? '');
}

/** A row per record in order of first appearance, with each step placed by when it happened. */
export function lanes(steps: TimelineStep[]): Lane[] {
  const positions: number[] = [];
  let passed = 0;
  steps.forEach((step, index) => {
    if (index) passed += Math.min(Math.max(0, Date.parse(step.at) - Date.parse(steps[index - 1].at)), LONGEST_GAP_MS);
    positions.push(passed);
  });
  const rows = new Map<string, Lane>();
  steps.forEach((step, index) => {
    const key = step.documentType && step.documentId ? `${step.documentType}/${step.documentId}` : '';
    const lane = rows.get(key) ?? { label: key ? about(step) : 'Account and other', dots: [] };
    // When every step has the same time, they keep their order.
    lane.dots.push({ index, left: passed ? (positions[index] / passed) * 100 : steps.length > 1 ? (index / (steps.length - 1)) * 100 : 50 });
    rows.set(key, lane);
  });
  return [...rows.values()];
}

export function shown(value: unknown): string {
  return value === null || value === undefined || value === '' ? '(empty)'
    : typeof value === 'object' ? JSON.stringify(value) : String(value);
}

/** A date for a `datetime-local` input, in the reader's own time zone. */
export function localInput(date: Date): string {
  return new Date(date.getTime() - date.getTimezoneOffset() * 60_000).toISOString().slice(0, 16);
}
