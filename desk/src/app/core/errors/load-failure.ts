import { HttpErrorResponse } from '@angular/common/http';

export interface LoadFailure {
  message: string;
  /** Trying again may help; it cannot when the record is gone or closed to the user. */
  retry: boolean;
}

/** What to tell someone when a record or list does not open. */
export function loadFailure(error: unknown): LoadFailure {
  return error instanceof HttpErrorResponse && [403, 404].includes(error.status)
    ? { message: 'It was removed, or you do not have access to it.', retry: false }
    : { message: 'Something went wrong.', retry: true };
}
