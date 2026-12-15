import { HttpErrorResponse } from '@angular/common/http';

/** What to tell someone when a record or list does not open. */
export function loadFailureMessage(error: unknown): string {
  return error instanceof HttpErrorResponse && [403, 404].includes(error.status)
    ? 'It was removed, or you do not have access to it.'
    : 'Something went wrong. Try again in a moment.';
}
