import { Routes } from '@angular/router';
import { ShellComponent } from './features/shell/shell.component';
import { sessionGuard, signedInGuard } from './core/auth/session-guard';
import {
  APP_ROUTE,
  CORE_DOCUMENTS_ROUTE,
  CUSTOMIZE_ROUTE,
  TRACE_ROUTE,
  TIMELINE_ROUTE,
  ASSISTANT_ROUTE,
  DEFAULT_DOCUMENT_VIEW_DATA_KEY,
  DESK_ROUTE,
  DEV_ROUTE,
  LOGIN_ROUTE,
  MODULE_ROUTE,
  SHARED_ROUTE, ANNOUNCEMENTS_ROUTE, APPROVALS_ROUTE, WORKFLOWS_ROUTE, USERS_ROUTE, NOTIFICATIONS_ROUTE, JOBS_ROUTE, BOTS_ROUTE, LOGS_ROUTE, BUILD_ROUTE,
  SIGNUP_ROUTE,
  CHANGE_PASSWORD_ROUTE,
  CONFIRM_ROUTE,
  RESET_PASSWORD_ROUTE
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
    path: RESET_PASSWORD_ROUTE,
    loadComponent: () => import('./features/auth/reset-password.component').then(m => m.ResetPasswordComponent)
  },
  {
    path: CHANGE_PASSWORD_ROUTE,
    canActivate: [signedInGuard],
    loadComponent: () => import('./features/auth/change-password.component').then(m => m.ChangePasswordComponent)
  },
  {
    path: CONFIRM_ROUTE,
    canActivate: [signedInGuard],
    loadComponent: () => import('./features/auth/confirm-identity.component').then(m => m.ConfirmIdentityComponent)
  },
  {
    path: DESK_ROUTE,
    component: ShellComponent,
    canActivate: [sessionGuard],
    canActivateChild: [sessionGuard],
    children: [
      { path: 'imports/:documentType', loadComponent: () => import('./features/imports/import.component').then(m => m.ImportComponent) },
      { path: 'reports/:name/builder', loadComponent: () => import('./features/reports/builder/report-builder.component').then(m => m.ReportBuilderComponent) },
      { path: 'reports/:name', loadComponent: () => import('./features/reports/report-view.component').then(m => m.ReportViewComponent) },
      { path: ASSISTANT_ROUTE, loadComponent: () => import('./features/assistant/assistant.component').then(m => m.AssistantComponent) },
      { path: `${ASSISTANT_ROUTE}/:id`, loadComponent: () => import('./features/assistant/assistant.component').then(m => m.AssistantComponent) },
      { path: TIMELINE_ROUTE, loadComponent: () => import('./features/timeline/timeline.component').then(m => m.TimelineComponent) },
      { path: TRACE_ROUTE, loadComponent: () => import('./features/trace/trace.component').then(m => m.TraceComponent) },
      { path: '', pathMatch: 'full', redirectTo: DEV_ROUTE },
      { path: DEV_ROUTE, loadChildren: () => import('./features/module-home/module-home.routes').then(m => m.DESK_HOME_ROUTES) },
      { path: WORKFLOWS_ROUTE, loadChildren: () => import('./features/module-home/module-home.routes').then(m => m.WORKFLOWS_HOME_ROUTES) },
      { path: APPROVALS_ROUTE, loadComponent: () => import('./features/workflow/my-approvals.component').then(m => m.MyApprovalsComponent) },
      { path: `${APPROVALS_ROUTE}/requests`, loadComponent: () => import('./features/workflow/workflow-requests.component').then(m => m.WorkflowRequestsComponent) },
      { path: SHARED_ROUTE, loadComponent: () => import('./features/sharing/shared-with-me.component').then(m => m.SharedWithMeComponent) },
      { path: ANNOUNCEMENTS_ROUTE, loadComponent: () => import('./features/notifications/announcements.component').then(m => m.AnnouncementsComponent) },
      { path: CORE_DOCUMENTS_ROUTE, loadComponent: () => import('./features/core-documents/core-documents.component').then(m => m.CoreDocumentsComponent) },
      { path: `${CORE_DOCUMENTS_ROUTE}/:documentType`, data: { [DEFAULT_DOCUMENT_VIEW_DATA_KEY]: true }, loadComponent: () => import('./features/list-view/list-view.component').then(m => m.ListViewComponent) },
      { path: `${CORE_DOCUMENTS_ROUTE}/:documentType/:name`, data: { [DEFAULT_DOCUMENT_VIEW_DATA_KEY]: true }, loadChildren: () => import('./features/document-view/document.routes').then(m => m.DOCUMENT_ROUTES) },
      { path: `${CUSTOMIZE_ROUTE}/:documentType`, loadChildren: () => import('./features/document-view/document.routes').then(m => m.CUSTOMIZE_ROUTES) },
      { path: 'new-document', loadChildren: () => import('./features/document-view/document.routes').then(m => m.NEW_DOCUMENT_ROUTES) },
      { path: `${MODULE_ROUTE}/:appId`, loadChildren: () => import('./features/module-home/module-home.routes').then(m => m.MODULE_HOME_ROUTES) },
      { path: `${APP_ROUTE}/RolePermission`, loadComponent: () => import('./features/role-permission/role-permission-manager/role-permission-manager.component').then(m => m.RolePermissionManagerComponent) },
      { path: `${APP_ROUTE}/RolePermission/list`, data: { documentType: 'RolePermission' }, loadComponent: () => import('./features/list-view/list-view.component').then(m => m.ListViewComponent) },
      { path: 'authentication/directory', loadComponent: () => import('./features/users/ad-settings.component').then(m => m.AdSettingsComponent) },
      { path: 'authentication/site-key', loadComponent: () => import('./features/users/site-key.component').then(m => m.SiteKeyComponent) },
      { path: NOTIFICATIONS_ROUTE, loadChildren: () => import('./features/module-home/module-home.routes').then(m => m.NOTIFICATIONS_HOME_ROUTES) },
      { path: JOBS_ROUTE, loadChildren: () => import('./features/module-home/module-home.routes').then(m => m.JOBS_HOME_ROUTES) },
      { path: BOTS_ROUTE, loadChildren: () => import('./features/module-home/module-home.routes').then(m => m.BOTS_HOME_ROUTES) },
      { path: BUILD_ROUTE, loadChildren: () => import('./features/module-home/module-home.routes').then(m => m.BUILD_HOME_ROUTES) },
      { path: LOGS_ROUTE, loadChildren: () => import('./features/module-home/module-home.routes').then(m => m.LOGS_HOME_ROUTES) },
      { path: USERS_ROUTE, loadChildren: () => import('./features/module-home/module-home.routes').then(m => m.USERS_HOME_ROUTES) },
      // A new user opens the user form; the Users screen itself shows existing people.
      { path: `${APP_ROUTE}/User/new`, redirectTo: `/${DESK_ROUTE}/${CORE_DOCUMENTS_ROUTE}/User/new` },
      { path: `${APP_ROUTE}/User`, loadComponent: () => import('./features/users/users.component').then(m => m.UsersComponent) },
      { path: `${APP_ROUTE}/User/:name`, loadComponent: () => import('./features/users/users.component').then(m => m.UsersComponent) },
      { path: `${APP_ROUTE}/AuditEvent`, loadComponent: () => import('./features/audit/audit.component').then(m => m.AuditComponent) },
      { path: `${APP_ROUTE}/AuditEvent/:name`, loadComponent: () => import('./features/audit/audit.component').then(m => m.AuditComponent) },
      { path: `${APP_ROUTE}/SystemMetric`, loadComponent: () => import('./features/system-metrics/system-metrics.component').then(m => m.SystemMetricsComponent) },
      { path: `${APP_ROUTE}/SystemMetric/:name`, loadComponent: () => import('./features/system-metrics/system-metrics.component').then(m => m.SystemMetricsComponent) },
      { path: `${APP_ROUTE}/ExceptionLog`, loadComponent: () => import('./features/exception-logs/exception-logs.component').then(m => m.ExceptionLogsComponent) },
      { path: `${APP_ROUTE}/ExceptionLog/:name`, loadComponent: () => import('./features/exception-logs/exception-logs.component').then(m => m.ExceptionLogsComponent) },
      { path: `${APP_ROUTE}/BackgroundJob`, loadComponent: () => import('./features/background-jobs/background-jobs.component').then(m => m.BackgroundJobsComponent) },
      { path: `${APP_ROUTE}/BackgroundJob/:name`, loadComponent: () => import('./features/background-jobs/background-jobs.component').then(m => m.BackgroundJobsComponent) },
      { path: `${APP_ROUTE}/:documentType`, data: { preload: true }, loadComponent: () => import('./features/list-view/list-view.component').then(m => m.ListViewComponent) },
      { path: `${APP_ROUTE}/:documentType/:name`, data: { preload: true }, loadChildren: () => import('./features/document-view/document.routes').then(m => m.DOCUMENT_ROUTES) },
      // A web page set to show in Desk: /desk/page/<its route>.
      {
        matcher: url => url.length > 1 && url[0]?.path === 'page' ? { consumed: url } : null,
        data: { embedded: true },
        loadComponent: () => import('./features/web-page/web-page-runtime.component').then(m => m.WebPageRuntimeComponent)
      },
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
