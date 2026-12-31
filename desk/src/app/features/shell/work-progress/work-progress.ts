/** One piece of the person's own long work, as Baobab.progress(key) sends it. */
export interface WorkProgress {
  key: string;
  state: 'RUNNING' | 'DONE' | 'FAILED';
  done: number;
  total: number;
  percent: number;
  message: string;
}

/** Reads a progress message's payload; null when it is not one. */
export function readProgress(payload: Record<string, unknown> | undefined): WorkProgress | null {
  if (!payload || typeof payload['key'] !== 'string') return null;
  const state = payload['state'];
  if (state !== 'RUNNING' && state !== 'DONE' && state !== 'FAILED') return null;
  return {
    key: payload['key'],
    state,
    done: Number(payload['done'] ?? 0),
    total: Number(payload['total'] ?? -1),
    percent: Number(payload['percent'] ?? -1),
    message: String(payload['message'] ?? ''),
  };
}

/** "45%", "1,200 of 5,000", or "12,000 so far" when the total is not known. */
export function amount(work: WorkProgress): string {
  if (work.state === 'DONE') return 'Done';
  if (work.state === 'FAILED') return 'Stopped';
  const done = work.done.toLocaleString();
  if (work.total < 0) return `${done} so far`;
  return `${done} of ${work.total.toLocaleString()}`;
}
