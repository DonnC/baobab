import { HttpErrorResponse, HttpInterceptorFn } from '@angular/common/http';
import { inject } from '@angular/core';
import { catchError, throwError } from 'rxjs';

import {
  HTTP_STATUS_FORBIDDEN,
  HTTP_STATUS_SERVER_ERROR,
  HTTP_STATUS_UNAUTHORIZED
} from '../../utils/constants/http-status.const';
import { HANDLES_RECORD_CONFLICT, SILENT_HTTP_ERROR } from './http-context-tokens';
import { isRecordConflict } from '../errors/record-conflict';
import { BrowserAuth } from '../auth/browser-auth';
import { Router } from '@angular/router';
import { BbOverlay } from '@baobab/ui-angular';
import { apiPath } from './deployment.interceptor';
import { needsConfirmation, sendToConfirm } from '../auth/identity-confirmation';

const resolveMessage = (error: HttpErrorResponse): string => {
  if (typeof error.error?.detail === 'string') {
    // Shown on its own below the message, where it can be copied.
    return error.error.detail.replace(` (${error.error.code}, ${error.error.reference})`, '');
  }

  switch (error.status) {
    case HTTP_STATUS_UNAUTHORIZED:
      return 'Your session is not authorized for this request.';
    case HTTP_STATUS_FORBIDDEN:
      return 'You do not have permission to perform this action.';
    case HTTP_STATUS_SERVER_ERROR:
      return 'The server failed while processing your request.';
    default:
      return error.message || 'The request failed.';
  }
};

/** The reference of an error people cannot fix themselves; one they can, such as a missing value, needs none. */
const resolveReference = (error: HttpErrorResponse): string | undefined =>
  (error.status >= HTTP_STATUS_SERVER_ERROR || error.status === HTTP_STATUS_FORBIDDEN) && typeof error.error?.reference === 'string'
    ? error.error.reference : undefined;

const resolveCode = (error: HttpErrorResponse): string | undefined =>
  typeof error.error?.code === 'string' ? error.error.code : undefined;

/** Says what did not happen, so people know whether their change was kept. */
const resolveTitle = (method: string, path = ''): string => {
  // Reads sent as POST (report rows, queries, previews) load something; nothing was being saved.
  if (/\/api\/(query\/|reports\/[^/]+\/rows$|reports\/preview$|print\/[^/]+\/preview)/.test(path)) return 'Could not load';
  if (/\/export$/.test(path)) return 'Not started';
  switch (method.toUpperCase()) {
    case 'GET':
      return 'Could not load';
    case 'DELETE':
      return 'Not deleted';
    default:
      return 'Not saved';
  }
};

export const httpErrorInterceptor: HttpInterceptorFn = (request, next) => {
  const overlay = inject(BbOverlay);
  const auth = inject(BrowserAuth);
  const router = inject(Router);

  return next(request).pipe(
    catchError((error: HttpErrorResponse) => {
      const url = new URL(request.url, location.origin);
      if (error.status === 401 && url.origin === location.origin && apiPath(url.pathname).startsWith('/api/')
          && apiPath(url.pathname) !== '/api/auth/login' && auth.hasSession()) {
        auth.clear();
        void router.navigateByUrl('/login');
      }
      // A sensitive change: the person confirms on Baobab's own page, then does it again.
      if (needsConfirmation(error) && url.origin === location.origin) {
        sendToConfirm();
        return throwError(() => error);
      }
      const handledByCaller = request.context.get(HANDLES_RECORD_CONFLICT) && isRecordConflict(error);
      if (!request.context.get(SILENT_HTTP_ERROR) && !handledByCaller) {
        overlay.showError(resolveTitle(request.method, apiPath(url.pathname)), resolveMessage(error), resolveReference(error), resolveCode(error));
      }

      return throwError(() => error);
    })
  );
};
