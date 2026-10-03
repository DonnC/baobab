import { CanActivateFn } from '@angular/router';
import { inject } from '@angular/core';
import { Router } from '@angular/router';
import { BrowserAuth } from './browser-auth';

export const sessionGuard: CanActivateFn = (route, state) => {
  return inject(BrowserAuth).hasSession() || inject(Router).createUrlTree(['/login'], { queryParams: { returnUrl: state.url } });
};
