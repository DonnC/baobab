import { provideHttpClient, withInterceptors } from '@angular/common/http';
import {
  ApplicationConfig,
  ErrorHandler,
  provideBrowserGlobalErrorListeners,
  provideZoneChangeDetection
} from '@angular/core';
import { provideAnimations } from '@angular/platform-browser/animations';
import { provideRouter, withInMemoryScrolling } from '@angular/router';
import { provideMonacoEditor } from 'ngx-monaco-editor-v2';
import { provideVfFlow } from 'vant-flow';
import { baobabLinkHref } from 'vant-flow/baobab';

import { GlobalErrorHandler } from './core/errors/global-error-handler';
import { authInterceptor } from './core/interceptors/auth.interceptor';
import { httpErrorInterceptor } from './core/interceptors/http-error.interceptor';
import { tenantInterceptor } from './core/interceptors/tenant.interceptor';
import { deploymentInterceptor } from './core/interceptors/deployment.interceptor';
import { routes } from './app.routes';
import { APP_ROUTE, DESK_ROUTE } from './utils/constants/routes.const';

const MONACO_BASE_URL =
  typeof window === 'undefined'
    ? '/assets/monaco-editor/vs'
    : new URL('assets/monaco-editor/vs', document.baseURI).href;

// Linked records open inside Desk, under whatever path Desk is served from.
const DESK_DOCUMENT_BASE =
  typeof window === 'undefined'
    ? `/${DESK_ROUTE}/${APP_ROUTE}`
    : new URL(`${DESK_ROUTE}/${APP_ROUTE}`, document.baseURI).pathname;

export const appConfig: ApplicationConfig = {
  providers: [
    provideBrowserGlobalErrorListeners(),
    provideZoneChangeDetection({ eventCoalescing: true }),
    provideAnimations(),
    provideMonacoEditor({
      baseUrl: MONACO_BASE_URL,
      requireConfig: {
        paths: { vs: MONACO_BASE_URL }
      }
    }),
    provideHttpClient(withInterceptors([tenantInterceptor, authInterceptor, httpErrorInterceptor, deploymentInterceptor])),
    provideRouter(routes, withInMemoryScrolling({ scrollPositionRestoration: 'top' })),
    provideVfFlow({ linkHref: baobabLinkHref(DESK_DOCUMENT_BASE) }),
    { provide: ErrorHandler, useClass: GlobalErrorHandler }
  ]
};
