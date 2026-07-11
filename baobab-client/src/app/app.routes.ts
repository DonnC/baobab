import { Routes } from '@angular/router';
import { CoreDocumentsComponent } from './features/core-documents/core-documents.component';
import { DocumentViewComponent } from './features/document-view/document-view.component';
import { DevHomeComponent } from './features/dev-mode/dev-home.component';
import { ListViewComponent } from './features/list-view/list-view.component';
import { ModuleHomeComponent } from './features/module-home/module-home.component';
import { NewDocumentComponent } from './features/new-document/new-document.component';
import { ShellComponent } from './features/shell/shell.component';
import { WebPageRuntimeComponent } from './features/web-page/web-page-runtime.component';
import { APP_ROUTE, CORE_DOCUMENTS_ROUTE, DESK_ROUTE, DEV_ROUTE, MODULE_ROUTE } from './utils/constants/routes.const';

export const routes: Routes = [
  { path: '', pathMatch: 'full', redirectTo: `${DESK_ROUTE}/${DEV_ROUTE}` },
  {
    path: DESK_ROUTE,
    component: ShellComponent,
    children: [
      { path: '', pathMatch: 'full', redirectTo: DEV_ROUTE },
      { path: DEV_ROUTE, component: DevHomeComponent },
      { path: CORE_DOCUMENTS_ROUTE, component: CoreDocumentsComponent },
      { path: 'new-document', component: NewDocumentComponent },
      { path: `${MODULE_ROUTE}/:appId`, component: ModuleHomeComponent },
      { path: `${APP_ROUTE}/:doctype`, component: ListViewComponent },
      { path: `${APP_ROUTE}/:doctype/:name`, component: DocumentViewComponent }
    ]
  },
  {
    matcher: url =>
      url.length > 0 && url[0]?.path !== DESK_ROUTE
        ? { consumed: url }
        : null,
    component: WebPageRuntimeComponent
  },
  { path: '**', redirectTo: `${DESK_ROUTE}/${DEV_ROUTE}` }
];
