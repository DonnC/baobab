import { HttpInterceptorFn } from '@angular/common/http';
import { inject } from '@angular/core';

import { RequestContextService } from '../auth/request-context.service';
import {
  HEADER_ACTOR,
  HEADER_AUTHORIZATION,
  HEADER_BEARER_PREFIX
} from '../../utils/constants/http-headers.const';

export const authInterceptor: HttpInterceptorFn = (request, next) => {
  const context = inject(RequestContextService);
  const actor = context.actor();
  const token = context.accessToken();
  const headers: Record<string, string> = {};

  if (!request.headers.has(HEADER_ACTOR) && actor) {
    headers[HEADER_ACTOR] = actor;
  }

  if (!request.headers.has(HEADER_AUTHORIZATION) && token) {
    headers[HEADER_AUTHORIZATION] = `${HEADER_BEARER_PREFIX}${token}`;
  }

  return Object.keys(headers).length > 0
    ? next(request.clone({ setHeaders: headers }))
    : next(request);
};
