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
    { label: 'User', documentType: 'User', icon: 'users' },
    { label: 'Files', documentType: 'File', icon: 'hard-drive' },
    { label: 'Client Script', documentType: 'ClientScript', icon: 'file-code-2' },
    { label: 'Web Pages', documentType: 'WebPage', icon: 'app-window' },
    { label: 'Exception Log', documentType: 'ExceptionLog', icon: 'file-archive' },
    { label: 'Apps', documentType: 'InstalledApp', icon: 'app-window' },
    { label: 'App Events', documentType: 'InstalledAppEvent', icon: 'zap' },
    { label: 'Role', documentType: 'Role', icon: 'shield-check' },
    { label: 'Role Permission', documentType: 'RolePermission', icon: 'key-round' },
    { label: 'Version', documentType: 'Version', icon: 'arrow-up-down' },
    { label: 'Background Job', documentType: 'BackgroundJob', icon: 'timer' },
    { label: 'Scheduled Job', documentType: 'ScheduledJob', icon: 'calendar-clock' },
    { label: 'System Metrics', documentType: 'SystemMetric', icon: 'activity' }
  ] as const;
  protected readonly visibleCoreLinks = computed(() => {
    const visibleDocuments = new Set(this.status()?.loaded_document_types ?? []);
    return this.coreLinks.filter(link => !('documentType' in link) || visibleDocuments.has(link.documentType));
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
    return 'route' in link ? link.route : ['/', DESK_ROUTE, APP_ROUTE, link.documentType];
  }
}
