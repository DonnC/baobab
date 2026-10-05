import { HttpInterceptorFn } from '@angular/common/http';
import { inject } from '@angular/core';
import { apiPath } from './deployment.interceptor';

import { RequestContextService } from '../auth/request-context.service';
import {
  HEADER_AUTHORIZATION,
  HEADER_BEARER_PREFIX
} from '../../utils/constants/http-headers.const';

export const authInterceptor: HttpInterceptorFn = (request, next) => {
  const context = inject(RequestContextService);
  const url = new URL(request.url, location.origin);
  if (url.origin !== location.origin || !apiPath(url.pathname).startsWith('/api/') || apiPath(url.pathname) === '/api/auth/login') return next(request);
  const token = context.accessToken();
  const headers: Record<string, string> = {};

  if (!request.headers.has(HEADER_AUTHORIZATION) && token) {
    headers[HEADER_AUTHORIZATION] = `${HEADER_BEARER_PREFIX}${token}`;
  }

  return Object.keys(headers).length > 0
    ? next(request.clone({ setHeaders: headers }))
    : next(request);
};
