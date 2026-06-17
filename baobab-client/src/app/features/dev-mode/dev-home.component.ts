import { AsyncPipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { RouterLink } from '@angular/router';

import { IconComponent } from '../../shared/ui/icon/icon.component';
import {
  APP_ROUTE,
  DESK_ROUTE,
  DEV_MODE_QUERY_PARAM,
  DEV_MODE_VALUE,
  MODULE_ROUTE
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
  protected readonly appRoute = APP_ROUTE;
  protected readonly deskRoute = DESK_ROUTE;
  protected readonly moduleRoute = MODULE_ROUTE;
  protected readonly builderQuery = { [DEV_MODE_QUERY_PARAM]: DEV_MODE_VALUE };

  protected accentClasses(accent: string): string {
    return {
      emerald: 'bg-[#effcf5] text-[#0c9b68] border-[#90e7bc]',
      blue: 'bg-[#eff5ff] text-[#3d73ff] border-[#b9d0ff]',
      amber: 'bg-[#fff8e7] text-[#c98512] border-[#ffd56f]',
      violet: 'bg-[#f5efff] text-[#7c3bff] border-[#d2c1ff]',
      cyan: 'bg-[#effbff] text-[#1097c7] border-[#96e7ff]',
      rose: 'bg-[#fff1f4] text-[#ed4666] border-[#ffc2cf]',
      slate: 'bg-[#f7faff] text-[#647aa3] border-[#d7e1f1]'
    }[accent] ?? 'bg-[#f7faff] text-[#647aa3] border-[#d7e1f1]';
  }
}
