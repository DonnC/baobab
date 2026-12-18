import { inject } from '@angular/core';
import { CanActivateFn, Router, Routes } from '@angular/router';

import { Session } from './core/session';

/** Nothing but the sign-in page opens without a session. The server checks every request again. */
const signedIn: CanActivateFn = (_route, state) =>
  inject(Session).user() ? true : inject(Router).createUrlTree(['/sign-in'], { queryParams: { next: state.url } });

/** Each page is its own download, fetched when it is first opened. */
export const routes: Routes = [
  { path: 'sign-in', title: 'Sign in · Task operations', loadComponent: () => import('./sign-in/sign-in').then(m => m.SignIn) },
  {
    path: '',
    canActivate: [signedIn],
    loadComponent: () => import('./shell/shell').then(m => m.Shell),
    children: [
      { path: '', pathMatch: 'full', title: 'Overview · Task operations', loadComponent: () => import('./overview/overview').then(m => m.OverviewPage) },
      { path: 'tasks', title: 'Tasks · Task operations', loadComponent: () => import('./tasks/task-list').then(m => m.TaskList) },
      { path: 'projects', title: 'Projects · Task operations', loadComponent: () => import('./projects/projects').then(m => m.Projects) },
      { path: 'build', title: 'Build your own · Task operations', loadComponent: () => import('./build/build').then(m => m.Build) },
    ],
  },
  { path: '**', redirectTo: '' },
];
