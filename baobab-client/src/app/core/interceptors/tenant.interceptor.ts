import { HttpInterceptorFn } from '@angular/common/http';
import { inject } from '@angular/core';
import { apiPath } from './deployment.interceptor';

import { RequestContextService } from '../auth/request-context.service';
import { HEADER_TENANT } from '../../utils/constants/http-headers.const';

export const tenantInterceptor: HttpInterceptorFn = (request, next) => {
  const context = inject(RequestContextService);
  const url = new URL(request.url, location.origin);
  if (url.origin !== location.origin || !apiPath(url.pathname).startsWith('/api/')) return next(request);
  const tenantId = context.tenantId();

  if (request.headers.has(HEADER_TENANT) || !tenantId) {
    return next(request);
  }

  return next(request.clone({ setHeaders: { [HEADER_TENANT]: tenantId } }));
};
