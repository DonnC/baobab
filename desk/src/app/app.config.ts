import { VF_HOST_SHOWS_CALL_ERRORS, VF_PROMPT_PASSWORDS } from 'vant-flow/config';
import { provideHttpClient, withInterceptors, withXhr } from '@angular/common/http';
import {
  ApplicationConfig,
  ErrorHandler,
  inject,
  provideAppInitializer,
  provideBrowserGlobalErrorListeners
} from '@angular/core';
import { provideRouter, withErrorBoundaries, withInMemoryScrolling, withPreloading, withViewTransitions } from '@angular/router';

import { BrokenPageComponent } from './core/errors/broken-page.component';
import { GlobalErrorHandler } from './core/errors/global-error-handler';
import { authInterceptor } from './core/interceptors/auth.interceptor';
import { httpErrorInterceptor } from './core/interceptors/http-error.interceptor';
import { tenantInterceptor } from './core/interceptors/tenant.interceptor';
import { deploymentInterceptor } from './core/interceptors/deployment.interceptor';
import { pageTransition } from './core/navigation/page-transition';
import { IdlePreloading } from './core/navigation/preloading';
import { routes } from './app.routes';
import { BrandingService } from './core/branding/branding.service';
import { UsageService } from './core/usage/usage.service';
import { WorkspaceSettingsService } from './core/settings/workspace-settings.service';
import { BB_TIME_ZONE } from '@baobab/ui-angular';

export const appConfig: ApplicationConfig = {
  providers: [
    // Desk's HTTP interceptor already says when a request fails; form scripts' frm.call stays quiet.
    { provide: VF_HOST_SHOWS_CALL_ERRORS, useValue: true },
    // Passwords are typed only on Baobab's own confirmation page, never in a dialog a form script opened.
    { provide: VF_PROMPT_PASSWORDS, useValue: false },
    // Exact times show in the workspace's time zone (System Settings → Regional).
    { provide: BB_TIME_ZONE, useFactory: () => { const settings = inject(WorkspaceSettingsService); return () => settings.timeZone(); } },
    provideBrowserGlobalErrorListeners(),
    provideHttpClient(withXhr(), withInterceptors([tenantInterceptor, authInterceptor, httpErrorInterceptor, deploymentInterceptor])),
    provideRouter(routes, withInMemoryScrolling({ scrollPositionRestoration: 'top' }),
      withPreloading(IdlePreloading),
      withViewTransitions({ skipInitialTransition: true, onViewTransitionCreated: pageTransition }),
      withErrorBoundaries({ defaultErrorComponent: BrokenPageComponent, onError: error => console.error(error) })),
    { provide: ErrorHandler, useClass: GlobalErrorHandler },
    // Never blocks start-up: built-in branding stays until the site's arrives.
    provideAppInitializer(() => { void inject(BrandingService).load(); inject(UsageService).watch(); })
  ]
};
