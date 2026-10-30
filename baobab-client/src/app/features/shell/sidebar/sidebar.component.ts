import { ChangeDetectionStrategy, Component, computed, input, output, signal } from '@angular/core';
import { RouterLink, RouterLinkActive } from '@angular/router';

import { BaobabSystemStatus, WorkspaceCatalog } from '../../../data-access/models/baobab-api.models';
import { IconComponent } from '../../../shared/ui/icon/icon.component';
import { APP_ROUTE, CORE_DOCUMENTS_ROUTE, DESK_ROUTE, DEV_ROUTE, MODULE_ROUTE } from '../../../utils/constants/routes.const';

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
  protected readonly modulesExpanded = signal(true);

  protected readonly deskRoute = DESK_ROUTE;
  protected readonly appRoute = APP_ROUTE;
  protected readonly coreDocumentsRoute = CORE_DOCUMENTS_ROUTE;
  protected readonly devRoute = DEV_ROUTE;
  protected readonly moduleRoute = MODULE_ROUTE;
  protected readonly coreLinks = [
    { label: 'Documents', route: ['/', DESK_ROUTE, CORE_DOCUMENTS_ROUTE], icon: 'book-open' },
    { label: 'User', doctype: 'User', icon: 'users' },
    { label: 'Files', doctype: 'File', icon: 'hard-drive' },
    { label: 'Client Script', doctype: 'ClientScript', icon: 'file-code-2' },
    { label: 'Web Pages', doctype: 'WebPage', icon: 'app-window' },
    { label: 'Exception Log', doctype: 'ExceptionLog', icon: 'file-archive' },
    { label: 'Apps', doctype: 'InstalledApp', icon: 'app-window' },
    { label: 'App Events', doctype: 'InstalledAppEvent', icon: 'zap' },
    { label: 'Role', doctype: 'Role', icon: 'shield-check' },
    { label: 'Role Permission', doctype: 'RolePermission', icon: 'key-round' },
    { label: 'Version', doctype: 'Version', icon: 'arrow-up-down' },
    { label: 'Background Job', doctype: 'BackgroundJob', icon: 'timer' },
    { label: 'Scheduled Job', doctype: 'ScheduledJob', icon: 'calendar-clock' },
    { label: 'System Metrics', doctype: 'SystemMetric', icon: 'activity' }
  ] as const;
  protected readonly visibleCoreLinks = computed(() => {
    const visibleDocuments = new Set(this.status()?.loaded_doctypes ?? []);
    return this.coreLinks.filter(link => !('doctype' in link) || visibleDocuments.has(link.doctype));
  });

  protected onToggle(): void {
    this.toggle.emit();
  }

  protected toggleModulesExpanded(): void {
    this.modulesExpanded.update(current => !current);
  }

  protected accentPanel(accent: string): string {
    return {
      emerald: 'bg-[#10353f] text-[#2fe0a0] ring-1 ring-white/6',
      blue: 'bg-[#162b4d] text-[#78a7ff] ring-1 ring-white/6',
      amber: 'bg-[#3a2b14] text-[#ffcd71] ring-1 ring-white/6',
      violet: 'bg-[#2d2448] text-[#bc9cff] ring-1 ring-white/6',
      cyan: 'bg-[#143240] text-[#7fd9ff] ring-1 ring-white/6',
      rose: 'bg-[#412130] text-[#ff9ebe] ring-1 ring-white/6',
      slate: 'bg-white/5 text-slate-300 ring-1 ring-white/6'
    }[accent] ?? 'bg-white/5 text-slate-300 ring-1 ring-white/6';
  }

  protected coreLinkRoute(link: (typeof this.coreLinks)[number]): readonly string[] {
    return 'route' in link ? link.route : ['/', DESK_ROUTE, APP_ROUTE, link.doctype];
  }
}
