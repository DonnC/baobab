import { EnvironmentProviders, Provider, effect, inject, provideEnvironmentInitializer } from '@angular/core';
import { Routes } from '@angular/router';
import { provideMonacoEditor } from 'ngx-monaco-editor-v2';
import { VF_LINK_CREATE_HREF, VF_PRINT_HANDLER, VfFlowConfig, clearVfLinkCaches, provideVfFlow } from 'vant-flow';
import { PrintRequestsService } from '../print/print-requests.service';
import { ShellStateService } from '../shell/shell-state.service';
import { resolveDocumentPermission } from '../../utils/helpers/workspace-catalog.helper';
import { baobabLinkHref } from 'vant-flow/baobab';

import { BrowserAuth } from '../../core/auth/browser-auth';
import { APP_ROUTE, DESK_ROUTE } from '../../utils/constants/routes.const';

const MONACO_BASE_URL =
  typeof window === 'undefined'
    ? '/assets/monaco-editor/vs'
    : new URL('assets/monaco-editor/vs', document.baseURI).href;

// Linked records open inside Desk, under whatever path Desk is served from.
const DESK_DOCUMENT_BASE =
  typeof window === 'undefined'
    ? `/${DESK_ROUTE}/${APP_ROUTE}`
    : new URL(`${DESK_ROUTE}/${APP_ROUTE}`, document.baseURI).pathname;

// The form engine and code editor are only needed once a record or form opens, so they load with these routes.
/** What forms and pages need; `options` adds to vant-flow's own for one route. */
export const deskForms = (options: VfFlowConfig = {}): Array<Provider | EnvironmentProviders> => [
  provideMonacoEditor({ baseUrl: MONACO_BASE_URL, requireConfig: { paths: { vs: MONACO_BASE_URL } } }),
  // Child tables show 10 rows a page with a row search; a field can opt out with pagination or searchable: false.
  provideVfFlow({ injectTheme: false, linkHref: baobabLinkHref(DESK_DOCUMENT_BASE), tablePagination: true, tableSearch: true, ...options }),
  // Link pickers offer "Create a new …" only to people allowed to create that type; it opens in a new tab.
  {
    provide: VF_LINK_CREATE_HREF,
    useFactory: () => {
      const shell = inject(ShellStateService);
      return (documentType: string) => resolveDocumentPermission(shell.status(), documentType).create
        ? `${DESK_DOCUMENT_BASE}/${encodeURIComponent(documentType)}/new` : null;
    }
  },
  // frm.print() opens the record's Print dialog (layouts, preview, PDF) rather than printing the screen.
  { provide: VF_PRINT_HANDLER, useFactory: () => { const requests = inject(PrintRequestsService); return () => requests.request(); } },
  // One person's Link search results are never shown to the next.
  provideEnvironmentInitializer(() => {
    const auth = inject(BrowserAuth);
    effect(() => { auth.user(); clearVfLinkCaches(); });
  })
];

export const DOCUMENT_ROUTES: Routes = [
  {
    path: '',
    data: { preload: true },
    providers: deskForms(),
    // The same leave check the builders use: unsaved edits on a form are not dropped by a click elsewhere.
    canDeactivate: [(form: { canLeave(): Promise<boolean> }) => form.canLeave()],
    loadComponent: () => import('./document-view.component').then(m => m.DocumentViewComponent)
  }
];

export const CUSTOMIZE_ROUTES: Routes = [
  {
    path: '',
    providers: deskForms(),
    loadComponent: () => import('../customize/customize-form.component').then(m => m.CustomizeFormComponent)
  }
];

export const NEW_DOCUMENT_ROUTES: Routes = [
  {
    path: '',
    providers: deskForms(),
    loadComponent: () => import('../new-document/new-document.component').then(m => m.NewDocumentComponent)
  }
];
