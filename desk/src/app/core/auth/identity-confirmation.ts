import { HttpErrorResponse } from '@angular/common/http';
import { CONFIRM_ROUTE } from '../../utils/constants/routes.const';

/** The server's code for "confirm it is you first" (CONFIRM_FIRST). */
export const CONFIRM_FIRST_CODE = 'BB-17';
/** Set by the confirmation page for the page it returns to, which then says to do the change again. */
export const CONFIRMED_FLAG = 'baobab.confirmed';

export function needsConfirmation(error: unknown): boolean {
  return error instanceof HttpErrorResponse && error.status === 403 && error.error?.code === CONFIRM_FIRST_CODE;
}

/**
 * Opens the confirmation page as a new page load, so no script running on this page carries over to where the
 * password is typed. It comes back here afterwards.
 */
export function sendToConfirm(): void {
  const back = location.pathname + location.search + location.hash;
  const page = new URL(CONFIRM_ROUTE, document.baseURI);
  page.searchParams.set('back', back);
  location.assign(page.toString());
}

/** A path on this site to return to; anything else (another site, a scheme) becomes Desk's home. */
export function safeBack(requested: string | null, home: string): string {
  if (!requested || !requested.startsWith('/') || requested.startsWith('//') || requested.startsWith('/\\')) return home;
  return requested;
}
