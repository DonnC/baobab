import { HttpErrorResponse } from '@angular/common/http';

import { HTTP_STATUS_CONFLICT } from '../../utils/constants/http-status.const';

const RECORD_CONFLICT_CODE = 'ERR-RES-007';

export const RECORD_CONFLICT_TITLE = 'Not saved: this record changed';
export const RECORD_CONFLICT_MESSAGE =
  'Someone else saved it while you were editing. Load the latest version? Your unsaved changes will be lost.';

/** Whether a save was refused because the record changed after it was loaded. */
export const isRecordConflict = (error: unknown): boolean =>
  error instanceof HttpErrorResponse
  && error.status === HTTP_STATUS_CONFLICT
  && error.error?.code === RECORD_CONFLICT_CODE;
