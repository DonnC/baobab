import { CanActivateFn } from '@angular/router';
import { inject } from '@angular/core';
import { Router } from '@angular/router';
import { BrowserAuth } from './browser-auth';

export const sessionGuard: CanActivateFn = async (route, state) => {
  const router = inject(Router);
  return await inject(BrowserAuth).restore()
    || router.createUrlTree(['/login'], { queryParams: { returnUrl: state.url } });
};
