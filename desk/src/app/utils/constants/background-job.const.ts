/** Persisted framework job states; keep aligned with BaobabConstants.JOB_STATUS_*. */
export const JOB_STATUS = { queued: 'Queued', running: 'Running', completed: 'Completed', failed: 'Failed' } as const;
export const JOB_STATES = Object.values(JOB_STATUS);
export const DEFAULT_JOB_QUEUE = 'normal';
export const JOB_RESULT_KIND = { json: 'JSON', document: 'DOCUMENT', file: 'FILE' } as const;
