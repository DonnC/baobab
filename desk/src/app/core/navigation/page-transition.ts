import { ActivatedRouteSnapshot, ViewTransitionInfo } from '@angular/router';

const path = (route: ActivatedRouteSnapshot): string => {
  const own = route.url.map(String);
  return [...own, ...(route.firstChild ? [path(route.firstChild)] : [])].join('/');
};

/** Fades between pages; a filter, tab or search on the same page changes at once, as does everything for people who prefer less motion. */
export function pageTransition({ transition, from, to }: ViewTransitionInfo): void {
  if (path(from) === path(to) || matchMedia('(prefers-reduced-motion: reduce)').matches) transition.skipTransition();
}
