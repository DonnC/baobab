import { AsyncPipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { RouterLink } from '@angular/router';

import { IconComponent } from '../../shared/ui/icon/icon.component';
import { StatusBadgeComponent } from '../../shared/ui/status-badge/status-badge.component';
import {
  APP_ROUTE,
  DESK_ROUTE,
  DEV_MODE_QUERY_PARAM,
  DEV_MODE_VALUE
} from '../../utils/constants/routes.const';
import { ShellStateService } from '../shell/shell-state.service';

@Component({
  selector: 'app-dev-home',
  imports: [AsyncPipe, RouterLink, StatusBadgeComponent, IconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './dev-home.component.html'
})
export class DevHomeComponent {
  protected readonly state = inject(ShellStateService);
  protected readonly deskRoute = DESK_ROUTE;
  protected readonly appRoute = APP_ROUTE;
  protected readonly builderQuery = { [DEV_MODE_QUERY_PARAM]: DEV_MODE_VALUE };
}
