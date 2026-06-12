import { ChangeDetectionStrategy, Component, input, output } from '@angular/core';
import { RouterLink, RouterLinkActive } from '@angular/router';

import { BaobabSystemStatus, WorkspaceCatalog } from '../../../data-access/models/baobab-api.models';
import { IconComponent } from '../../../shared/ui/icon/icon.component';
import { DESK_ROUTE, DEV_MODE_QUERY_PARAM, DEV_MODE_VALUE, DEV_ROUTE, MODULE_ROUTE } from '../../../utils/constants/routes.const';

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
  readonly toggle = output<void>();

  protected readonly deskRoute = DESK_ROUTE;
  protected readonly devRoute = DEV_ROUTE;
  protected readonly moduleRoute = MODULE_ROUTE;
  protected readonly devQuery = { [DEV_MODE_QUERY_PARAM]: DEV_MODE_VALUE };

  protected accentPanel(accent: string): string {
    return {
      emerald: 'bg-emerald-500/10 text-emerald-300 ring-1 ring-emerald-400/20',
      blue: 'bg-blue-500/10 text-blue-300 ring-1 ring-blue-400/20',
      amber: 'bg-amber-500/10 text-amber-300 ring-1 ring-amber-400/20',
      violet: 'bg-violet-500/10 text-violet-300 ring-1 ring-violet-400/20',
      cyan: 'bg-cyan-500/10 text-cyan-300 ring-1 ring-cyan-400/20',
      rose: 'bg-rose-500/10 text-rose-300 ring-1 ring-rose-400/20',
      slate: 'bg-slate-500/10 text-slate-300 ring-1 ring-slate-400/20'
    }[accent] ?? 'bg-slate-500/10 text-slate-300 ring-1 ring-slate-400/20';
  }
}
