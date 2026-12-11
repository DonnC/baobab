import { CanActivateFn } from '@angular/router';
import { inject } from '@angular/core';
import { Router } from '@angular/router';
import { BrowserAuth } from './browser-auth';

export const sessionGuard: CanActivateFn = async (route, state) => {
  const router = inject(Router);
  const auth = inject(BrowserAuth);
  if (!await auth.restore()) return router.createUrlTree(['/login'], { queryParams: { returnUrl: state.url } });
  return auth.passwordChangeRequired()
    ? router.createUrlTree(['/change-password'], { queryParams: { returnUrl: state.url } })
    : true;
};

/** Signed in, whether or not the password must still be changed. */
export const signedInGuard: CanActivateFn = async (route, state) => {
  const router = inject(Router);
  return await inject(BrowserAuth).restore()
    || router.createUrlTree(['/login'], { queryParams: { returnUrl: state.url } });
};
