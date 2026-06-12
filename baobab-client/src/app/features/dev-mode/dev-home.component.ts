import { AsyncPipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { RouterLink } from '@angular/router';

import { IconComponent } from '../../shared/ui/icon/icon.component';
import {
  APP_ROUTE,
  DESK_ROUTE,
  DEV_MODE_QUERY_PARAM,
  DEV_MODE_VALUE
} from '../../utils/constants/routes.const';
import { ShellStateService } from '../shell/shell-state.service';

@Component({
  selector: 'app-dev-home',
  imports: [AsyncPipe, RouterLink, IconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './dev-home.component.html'
})
export class DevHomeComponent {
  protected readonly state = inject(ShellStateService);
  protected readonly deskRoute = DESK_ROUTE;
  protected readonly appRoute = APP_ROUTE;
  protected readonly builderQuery = { [DEV_MODE_QUERY_PARAM]: DEV_MODE_VALUE };

  protected accentClasses(accent: string): string {
    return {
      emerald: 'bg-emerald-50 text-emerald-600 border-emerald-200',
      blue: 'bg-blue-50 text-blue-600 border-blue-200',
      amber: 'bg-amber-50 text-amber-600 border-amber-200',
      violet: 'bg-violet-50 text-violet-600 border-violet-200',
      cyan: 'bg-cyan-50 text-cyan-600 border-cyan-200',
      rose: 'bg-rose-50 text-rose-600 border-rose-200',
      slate: 'bg-slate-50 text-slate-600 border-slate-200'
    }[accent] ?? 'bg-slate-50 text-slate-600 border-slate-200';
  }
}
