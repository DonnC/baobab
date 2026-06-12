import { ChangeDetectionStrategy, Component, input } from '@angular/core';
import { RouterLink, RouterLinkActive } from '@angular/router';

import { BaobabSystemStatus, WorkspaceCatalog } from '../../../data-access/models/baobab-api.models';
import { IconComponent } from '../../../shared/ui/icon/icon.component';
import { APP_ROUTE, DESK_ROUTE, DEV_MODE_QUERY_PARAM, DEV_MODE_VALUE, DEV_ROUTE } from '../../../utils/constants/routes.const';

@Component({
  selector: 'app-sidebar',
  imports: [RouterLink, RouterLinkActive, IconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './sidebar.component.html'
})
export class SidebarComponent {
  readonly catalog = input<WorkspaceCatalog | null>(null);
  readonly collapsed = input(false);
  readonly status = input<BaobabSystemStatus | null>(null);

  protected readonly deskRoute = DESK_ROUTE;
  protected readonly appRoute = APP_ROUTE;
  protected readonly devRoute = DEV_ROUTE;
  protected readonly devQuery = { [DEV_MODE_QUERY_PARAM]: DEV_MODE_VALUE };
}
