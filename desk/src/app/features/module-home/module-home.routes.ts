import { Routes } from '@angular/router';

import { deskForms } from '../document-view/document.routes';
import { HOME_BLOCKS } from './app-home-blocks';

export const MODULE_HOME_ROUTES: Routes = [
  { path: '', providers: deskForms({ pageBlocks: HOME_BLOCKS }), loadComponent: () => import('./module-home.component').then(m => m.ModuleHomeComponent) }
];
