import { Routes } from '@angular/router';
import { DocumentViewComponent } from './features/document-view/document-view.component';
import { DevHomeComponent } from './features/dev-mode/dev-home.component';
import { ListViewComponent } from './features/list-view/list-view.component';
import { ShellComponent } from './features/shell/shell.component';
import { APP_ROUTE, DESK_ROUTE, DEV_ROUTE } from './utils/constants/routes.const';

export const routes: Routes = [
  { path: '', pathMatch: 'full', redirectTo: `${DESK_ROUTE}/${DEV_ROUTE}` },
  {
    path: DESK_ROUTE,
    component: ShellComponent,
    children: [
      { path: '', pathMatch: 'full', redirectTo: DEV_ROUTE },
      { path: DEV_ROUTE, component: DevHomeComponent },
      { path: `${APP_ROUTE}/:doctype`, component: ListViewComponent },
      { path: `${APP_ROUTE}/:doctype/:name`, component: DocumentViewComponent }
    ]
  },
  { path: '**', redirectTo: `${DESK_ROUTE}/${DEV_ROUTE}` }
];
