import { ChangeDetectionStrategy, Component, computed, inject, input, output, signal } from '@angular/core';
import { AutomationService } from '../../automation/automation.service';
import { RouterLink, RouterLinkActive } from '@angular/router';
import { BbIcon } from '@baobab/ui-angular';
import { WorkflowService } from '../../workflow/workflow.service';
import { BrandingService } from '../../../core/branding/branding.service';

import { BaobabSystemStatus, WorkspaceCatalog } from '../../../data-access/models/baobab-api.models';
import { APP_ROUTE, CORE_DOCUMENTS_ROUTE, DESK_ROUTE, DEV_ROUTE, MODULE_ROUTE, SHARED_ROUTE, APPROVALS_ROUTE, WORKFLOWS_ROUTE, USERS_ROUTE } from '../../../utils/constants/routes.const';
import { isWorkspaceBuilder } from '../../../utils/helpers/workspace-catalog.helper';

const COLLAPSED_GROUPS_KEY = 'baobab.desk.sidebar.collapsed';
type CoreLink = { label: string; icon: string; route?: readonly string[]; documentType?: string };

function readCollapsedGroups(): ReadonlySet<string> {
  try { return new Set(JSON.parse(localStorage.getItem(COLLAPSED_GROUPS_KEY) ?? '[]') as string[]); }
  catch { return new Set(); }
}

@Component({
  selector: 'app-sidebar',
  imports: [RouterLink, RouterLinkActive, BbIcon],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './sidebar.component.html'
})
export class SidebarComponent {
  protected readonly automation = inject(AutomationService);
  protected readonly branding = inject(BrandingService);
  readonly catalog = input<WorkspaceCatalog | null>(null);
  readonly collapsed = input(false);
  readonly status = input<BaobabSystemStatus | null>(null);
  readonly toggle = output<void>();
  protected readonly modulesExpanded = signal(true);
  // A long module list gets a filter; a short one is easier to scan as it is.
  protected readonly moduleFilterThreshold = 8;
  protected readonly moduleQuery = signal('');
  protected readonly modules = computed(() => this.catalog()?.appSections ?? []);
  protected readonly visibleModules = computed(() => {
    const query = this.collapsed() ? '' : this.moduleQuery().trim().toLowerCase();
    return query
      ? this.modules().filter(section => `${section.appLabel} ${section.appId}`.toLowerCase().includes(query))
      : this.modules();
  });

  protected readonly deskRoute = DESK_ROUTE;
  protected readonly sharedRoute = SHARED_ROUTE;
  protected readonly approvalsRoute = APPROVALS_ROUTE;
  private readonly workflows = inject(WorkflowService);
  protected readonly approvals = this.workflows.count;

  constructor() {
    this.workflows.refreshCount();
  }
  protected readonly appRoute = APP_ROUTE;
  protected readonly coreDocumentsRoute = CORE_DOCUMENTS_ROUTE;
  protected readonly devRoute = DEV_ROUTE;
  protected readonly moduleRoute = MODULE_ROUTE;
  protected readonly coreGroups = [
    {
      label: 'Access',
      links: [
        { label: 'Users', documentType: 'User', icon: 'users', route: ['/', DESK_ROUTE, USERS_ROUTE] },
        { label: 'Roles', documentType: 'Role', icon: 'shield-check' },
        { label: 'Permissions', documentType: 'RolePermission', icon: 'key-round' },
        { label: 'Connected Apps', documentType: 'ConnectedApp', icon: 'log-in' }
      ]
    },
    {
      label: 'Settings',
      links: [
        { label: 'Workflows', documentType: 'Workflow', icon: 'check-check', route: ['/', DESK_ROUTE, WORKFLOWS_ROUTE] },
        { label: 'Branding', documentType: 'Branding', icon: 'palette' },
        { label: 'AI Settings', documentType: 'AiSettings', icon: 'sparkles' },
        { label: 'Notification Channels', documentType: 'NotificationChannel', icon: 'bell' },
        { label: 'Notification Templates', documentType: 'NotificationTemplate', icon: 'file-text' },
        { label: 'Notification Rules', documentType: 'NotificationRule', icon: 'zap' },
        { label: 'Email Layout', documentType: 'EmailLayout', icon: 'mail' }
      ]
    },
    {
      label: 'Build',
      links: [
        { label: 'Documents', route: ['/', DESK_ROUTE, CORE_DOCUMENTS_ROUTE], icon: 'book-open' },
        { label: 'Client Scripts', documentType: 'ClientScript', icon: 'file-code-2' },
        { label: 'Web Pages', documentType: 'WebPage', icon: 'app-window' },
        { label: 'Apps', documentType: 'InstalledApp', icon: 'package' },
        { label: 'Files', documentType: 'File', icon: 'hard-drive' }
      ]
    },
    {
      label: 'Operations',
      links: [
        { label: 'Background Jobs', documentType: 'BackgroundJob', icon: 'timer' },
        { label: 'Scheduled Jobs', documentType: 'ScheduledJob', icon: 'calendar-clock' },
        { label: 'App Events', documentType: 'InstalledAppEvent', icon: 'zap' },
        { label: 'Activity', documentType: 'AuditEvent', icon: 'shield-check' },
        { label: 'Notifications', documentType: 'Notification', icon: 'bell' },
        { label: 'Deliveries', documentType: 'NotificationDelivery', icon: 'truck' },
        { label: 'Exceptions', documentType: 'ExceptionLog', icon: 'file-archive' },
        { label: 'Versions', documentType: 'Version', icon: 'arrow-up-down' },
        { label: 'Metrics', documentType: 'SystemMetric', icon: 'activity' }
      ]
    }
  ] as const;
  // Only what this user may open is listed; empty groups disappear. Plain users can read some
  // builder documents (forms need their client scripts), so Build and Operations are for builders only.
  protected readonly visibleCoreGroups = computed(() => {
    const visibleDocuments = new Set(this.status()?.loaded_document_types ?? []);
    const builder = isWorkspaceBuilder(this.status());
    return this.coreGroups
      .filter(group => builder || group.label === 'Access' || group.label === 'Settings')
      .map(group => ({
        label: group.label,
        links: group.links.filter(link => !('documentType' in link) || visibleDocuments.has(link.documentType))
      }))
      .filter(group => group.links.length > 0);
  });
  private readonly collapsedGroups = signal<ReadonlySet<string>>(readCollapsedGroups());

  protected isGroupOpen(label: string): boolean {
    return !this.collapsedGroups().has(label);
  }

  protected toggleGroup(label: string): void {
    this.collapsedGroups.update(current => {
      const next = new Set(current);
      if (!next.delete(label)) next.add(label);
      try { localStorage.setItem(COLLAPSED_GROUPS_KEY, JSON.stringify([...next])); } catch { /* preference only */ }
      return next;
    });
  }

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
      slate: 'bg-card/5 text-slate-300 ring-1 ring-white/6'
    }[accent] ?? 'bg-card/5 text-slate-300 ring-1 ring-white/6';
  }

  protected coreLinkRoute(link: CoreLink): readonly string[] {
    return link.route ?? ['/', DESK_ROUTE, APP_ROUTE, link.documentType ?? ''];
  }
}
