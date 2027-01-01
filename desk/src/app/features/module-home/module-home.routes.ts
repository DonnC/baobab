import { Routes } from '@angular/router';

import { deskForms } from '../document-view/document.routes';
import { HOME_BLOCKS } from './app-home-blocks';

const forms = deskForms({ pageBlocks: HOME_BLOCKS });

export const DESK_HOME_ROUTES: Routes = [
  { path: '', providers: forms, loadComponent: () => import('../dev-mode/dev-home.component').then(m => m.DevHomeComponent) }
];

export const WORKFLOWS_HOME_ROUTES: Routes = [
  { path: '', providers: forms, loadComponent: () => import('../workflow/workflows-home.component').then(m => m.WorkflowsHomeComponent) },
  {
    path: 'builder/:name', loadComponent: () => import('../workflow/builder/workflow-builder.component').then(m => m.WorkflowBuilderComponent),
    canDeactivate: [(builder: { canLeave(): Promise<boolean> }) => builder.canLeave()]
  }
];

export const USERS_HOME_ROUTES: Routes = [
  { path: '', providers: forms, loadComponent: () => import('../users/users-home.component').then(m => m.UsersHomeComponent) }
];

const frameworkHome = () => import('./framework-home.component').then(m => m.FrameworkHomeComponent);

export const NOTIFICATIONS_HOME_ROUTES: Routes = [
  { path: '', providers: forms, data: { homeId: 'notifications', title: 'Notifications' }, loadComponent: frameworkHome }
];

export const JOBS_HOME_ROUTES: Routes = [
  { path: '', providers: forms, data: { homeId: 'jobs', title: 'Jobs' }, loadComponent: frameworkHome }
];

export const BOTS_HOME_ROUTES: Routes = [
  { path: '', providers: forms, data: { homeId: 'bots', title: 'Bots' }, loadComponent: frameworkHome }
];

export const LOGS_HOME_ROUTES: Routes = [
  { path: '', providers: forms, data: { homeId: 'logs', title: 'Logs' }, loadComponent: frameworkHome }
];

export const BUILD_HOME_ROUTES: Routes = [
  { path: '', providers: forms, data: { homeId: 'build', title: 'Build' }, loadComponent: frameworkHome },
  {
    path: 'print-builder/:name', providers: forms, loadComponent: () => import('../print/print-builder.component').then(m => m.PrintBuilderComponent),
    canDeactivate: [(builder: { canLeave(): Promise<boolean> }) => builder.canLeave()]
  }
];

export const MODULE_HOME_ROUTES: Routes = [
  { path: '', providers: forms, loadComponent: () => import('./module-home.component').then(m => m.ModuleHomeComponent) }
];
