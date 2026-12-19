import { HttpInterceptorFn } from '@angular/common/http';

/** Supplied by the server, independent of how many portals are deployed. */
export function deploymentBasePath(): string {
  return document.querySelector('meta[name="baobab-base-path"]')?.getAttribute('content') ?? '';
}

export function apiPath(pathname: string): string {
  const prefix = deploymentBasePath();
  return prefix && pathname.startsWith(prefix + '/') ? pathname.slice(prefix.length) : pathname;
}

export const deploymentInterceptor: HttpInterceptorFn = (request, next) => {
  const prefix = deploymentBasePath();
  return next(prefix && (request.url.startsWith('/api/') || request.url.startsWith('/files/'))
    ? request.clone({ url: prefix + request.url }) : request);
};
