import { ApplicationConfig, inject, provideAppInitializer } from '@angular/core';
import { provideRouter, withComponentInputBinding } from '@angular/router';

import { routes } from './app.routes';
import { Session } from './core/session';

export const appConfig: ApplicationConfig = {
  providers: [
    provideRouter(routes, withComponentInputBinding()),
    // Coming back from Baobab's sign-in page has to finish before the first page opens.
    provideAppInitializer(() => inject(Session).finishSignIn()),
  ],
};
