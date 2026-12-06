import { Routes } from '@angular/router';
import { ShellComponent } from './features/shell/shell.component';
import { sessionGuard } from './core/auth/session-guard';
import {
  APP_ROUTE,
  CORE_DOCUMENTS_ROUTE,
  DESK_ROUTE,
  DEV_ROUTE,
  LOGIN_ROUTE,
  MODULE_ROUTE,
  SIGNUP_ROUTE
} from './utils/constants/routes.const';

export const routes: Routes = [
  { path: '', pathMatch: 'full', redirectTo: LOGIN_ROUTE },
  {
    path: LOGIN_ROUTE,
    loadComponent: () => import('./features/auth/login.component').then(m => m.LoginComponent)
  },
  {
    path: SIGNUP_ROUTE,
    loadComponent: () => import('./features/auth/signup.component').then(m => m.SignupComponent)
  },
  {
    path: DESK_ROUTE,
    component: ShellComponent,
    canActivate: [sessionGuard],
    canActivateChild: [sessionGuard],
    children: [
      { path: 'imports/:documentType', loadComponent: () => import('./features/imports/import.component').then(m => m.ImportComponent) },
      { path: 'automation', loadComponent: () => import('./features/automation/automation.component').then(m => m.AutomationComponent) },
      { path: '', pathMatch: 'full', redirectTo: DEV_ROUTE },
      { path: DEV_ROUTE, loadComponent: () => import('./features/dev-mode/dev-home.component').then(m => m.DevHomeComponent) },
      { path: CORE_DOCUMENTS_ROUTE, loadComponent: () => import('./features/core-documents/core-documents.component').then(m => m.CoreDocumentsComponent) },
      { path: 'new-document', loadChildren: () => import('./features/document-view/document.routes').then(m => m.NEW_DOCUMENT_ROUTES) },
      { path: `${MODULE_ROUTE}/:appId`, loadComponent: () => import('./features/module-home/module-home.component').then(m => m.ModuleHomeComponent) },
      { path: `${APP_ROUTE}/RolePermission`, loadComponent: () => import('./features/role-permission/role-permission-manager/role-permission-manager.component').then(m => m.RolePermissionManagerComponent) },
      { path: `${APP_ROUTE}/RolePermission/list`, data: { documentType: 'RolePermission' }, loadComponent: () => import('./features/list-view/list-view.component').then(m => m.ListViewComponent) },
      { path: `${APP_ROUTE}/:documentType`, loadComponent: () => import('./features/list-view/list-view.component').then(m => m.ListViewComponent) },
      { path: `${APP_ROUTE}/:documentType/:name`, loadChildren: () => import('./features/document-view/document.routes').then(m => m.DOCUMENT_ROUTES) },
      // A mistyped Desk address stays in Desk, signed in, rather than looking like a sign-out.
      { path: '**', redirectTo: DEV_ROUTE }
    ]
  },
  {
    matcher: url =>
      url.length > 0 && ![DESK_ROUTE, LOGIN_ROUTE, SIGNUP_ROUTE].includes(url[0]?.path ?? '')
        ? { consumed: url }
        : null,
    loadComponent: () => import('./features/web-page/web-page-runtime.component').then(m => m.WebPageRuntimeComponent)
  },
  { path: '**', redirectTo: LOGIN_ROUTE }
];
