import { HttpErrorResponse, HttpInterceptorFn } from '@angular/common/http';
import { inject } from '@angular/core';
import { catchError, throwError } from 'rxjs';

import { OverlayManagerService } from '../../shared/ui/dialog/overlay-manager.service';
import {
  HTTP_STATUS_FORBIDDEN,
  HTTP_STATUS_SERVER_ERROR,
  HTTP_STATUS_UNAUTHORIZED
} from '../../utils/constants/http-status.const';
import { SILENT_HTTP_ERROR } from './http-context-tokens';

const resolveMessage = (error: HttpErrorResponse): string => {
  if (typeof error.error?.message === 'string') {
    return error.error.message;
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

export const httpErrorInterceptor: HttpInterceptorFn = (request, next) => {
  const overlay = inject(OverlayManagerService);

  return next(request).pipe(
    catchError((error: HttpErrorResponse) => {
      if (!request.context.get(SILENT_HTTP_ERROR)) {
        overlay.showError('Request Failed', resolveMessage(error));
      }

      return throwError(() => error);
    })
  );
};
