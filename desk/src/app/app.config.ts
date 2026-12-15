import { provideHttpClient, withInterceptors } from '@angular/common/http';
import {
  ApplicationConfig,
  ErrorHandler,
  inject,
  provideAppInitializer,
  provideBrowserGlobalErrorListeners,
  provideZoneChangeDetection
} from '@angular/core';
import { provideAnimations } from '@angular/platform-browser/animations';
import { provideRouter, withInMemoryScrolling } from '@angular/router';

import { GlobalErrorHandler } from './core/errors/global-error-handler';
import { authInterceptor } from './core/interceptors/auth.interceptor';
import { httpErrorInterceptor } from './core/interceptors/http-error.interceptor';
import { tenantInterceptor } from './core/interceptors/tenant.interceptor';
import { deploymentInterceptor } from './core/interceptors/deployment.interceptor';
import { routes } from './app.routes';
import { BrandingService } from './core/branding/branding.service';

export const appConfig: ApplicationConfig = {
  providers: [
    provideBrowserGlobalErrorListeners(),
    provideZoneChangeDetection({ eventCoalescing: true }),
    provideAnimations(),
    provideHttpClient(withInterceptors([tenantInterceptor, authInterceptor, httpErrorInterceptor, deploymentInterceptor])),
    provideRouter(routes, withInMemoryScrolling({ scrollPositionRestoration: 'top' })),
    { provide: ErrorHandler, useClass: GlobalErrorHandler },
    // Never blocks start-up: built-in branding stays until the site's arrives.
    provideAppInitializer(() => { void inject(BrandingService).load(); })
  ]
};
