import { Injectable, inject } from '@angular/core';
import { PreloadingStrategy, Route, Router } from '@angular/router';
import { EMPTY, Observable, defer, switchMap } from 'rxjs';

import { DESK_ROUTE, LOGIN_ROUTE } from '../../utils/constants/routes.const';

const idle = (): Promise<void> => new Promise(done =>
  'requestIdleCallback' in globalThis ? requestIdleCallback(() => done()) : setTimeout(done, 1000));

/** Fetches routes marked `data: { preload: true }` once the browser is idle, so lists and forms open at once. */
@Injectable({ providedIn: 'root' })
export class IdlePreloading implements PreloadingStrategy {
  private readonly router = inject(Router);

  preload(route: Route, load: () => Observable<unknown>): Observable<unknown> {
    const inDesk = [DESK_ROUTE, LOGIN_ROUTE].some(path => this.router.url.startsWith(`/${path}`));
    const saving = (navigator as Navigator & { connection?: { saveData?: boolean } }).connection?.saveData;
    return route.data?.['preload'] && inDesk && !saving ? defer(idle).pipe(switchMap(load)) : EMPTY;
  }
}
