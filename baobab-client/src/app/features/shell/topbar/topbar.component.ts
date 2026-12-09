import { initials } from '../../../utils/helpers/initials.helper';
import { ChangeDetectionStrategy, Component, ElementRef, HostListener, computed, inject, input, output, signal } from '@angular/core';
import { Router } from '@angular/router';
import { BrowserAuth } from '../../../core/auth/browser-auth';

import { RealtimeMessage, RequestContext, WorkspaceCatalog } from '../../../data-access/models/baobab-api.models';
import { IconComponent } from '../../../shared/ui/icon/icon.component';
import { Datetime } from '../../../shared/ui/datetime/datetime';
import { APP_ROUTE, ASSISTANT_ROUTE, DESK_ROUTE, DEV_ROUTE, MODULE_ROUTE } from '../../../utils/constants/routes.const';
import { AssistantService } from '../../assistant/assistant.service';

type NotificationTab = 'all' | 'mentions' | 'assigned' | 'alerts';

@Component({
  selector: 'app-topbar',
  imports: [Datetime, IconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './topbar.component.html'
})
export class TopbarComponent {
  private readonly router = inject(Router);
  private readonly auth = inject(BrowserAuth);
  protected async signOut(): Promise<void> {
    try { await this.auth.logout(); }
    catch { window.alert('Local sign-out completed, but the server could not revoke the session. It expires automatically.'); }
  }
  private readonly host = inject(ElementRef<HTMLElement>);
  private readonly assistant = inject(AssistantService);
  /** Shown to anyone allowed to use the assistant; its page explains when it still needs setting up. */
  protected readonly showAssistant = computed(() => {
    const status = this.assistant.status();
    return !!status && status.site_enabled && (status.can_use || status.can_configure);
  });
  constructor() { void this.assistant.loadStatus(); }
  protected openAssistant(): void { void this.router.navigate(['/', DESK_ROUTE, ASSISTANT_ROUTE]); }

  readonly context = input.required<RequestContext>();
  readonly catalog = input<WorkspaceCatalog | null>(null);
  /** Builders see the development-mode badge; plain users have no use for it. */
  readonly builder = input(false);
  readonly notifications = input<RealtimeMessage[]>([]);
  readonly realtimeState = input<'idle' | 'connecting' | 'connected'>('idle');
  readonly dismissNotification = output<string>();
  readonly toggleSidebar = output<void>();

  protected readonly trayOpen = signal(false);
  protected readonly accountOpen = signal(false);
  protected readonly searchOpen = signal(false);
  protected readonly searchQuery = signal('');
  protected readonly activeTab = signal<NotificationTab>('all');
  protected readonly searchResults = computed(() => {
    const query = this.searchQuery().trim().toLowerCase();
    const catalog = this.catalog();
    const records = [
      { label: 'Workspace', type: 'Action', meta: 'Desk home', route: ['/', DESK_ROUTE, DEV_ROUTE] },
      ...(catalog?.appSections ?? []).map(section => ({
        label: section.appLabel,
        type: 'Module',
        meta: section.description,
        route: ['/', DESK_ROUTE, MODULE_ROUTE, section.appId]
      })),
      ...(catalog?.systemDocuments ?? []).map(document => ({
        label: document.label,
        type: 'Core',
        meta: document.description,
        route: ['/', DESK_ROUTE, APP_ROUTE, document.documentType]
      }))
    ];

    if (!query) {
      return records.slice(0, 6);
    }

    return records
      .filter(item => `${item.label} ${item.type} ${item.meta}`.toLowerCase().includes(query))
      .slice(0, 8);
  });
  protected readonly filteredNotifications = computed(() => {
    const tab = this.activeTab();
    if (tab === 'all') {
      return this.notifications();
    }

    return this.notifications().filter(notification => {
      const haystack = [
        notification.category,
        notification.title,
        notification.message,
        String(notification.payload?.['type'] ?? '')
      ]
        .filter(Boolean)
        .join(' ')
        .toLowerCase();

      return tab === 'mentions'
        ? haystack.includes('mention')
        : tab === 'assigned'
          ? haystack.includes('assign')
          : haystack.includes('alert') || haystack.includes('system');
    });
  });

  protected onToggleSidebar(): void {
    this.toggleSidebar.emit();
  }

  protected toggleTray(): void {
    this.accountOpen.set(false);
    this.trayOpen.update(current => !current);
  }

  protected toggleAccount(): void {
    this.trayOpen.set(false);
    this.accountOpen.update(current => !current);
  }

  protected openSearch(): void {
    this.searchOpen.set(true);
  }

  protected closeSearch(): void {
    this.searchOpen.set(false);
    this.searchQuery.set('');
  }

  protected navigateTo(route: string[]): void {
    this.closeSearch();
    void this.router.navigate(route);
  }

  protected dismiss(createdAt: string): void {
    this.dismissNotification.emit(createdAt);
  }

  protected dismissAll(): void {
    for (const notification of this.notifications()) {
      this.dismiss(notification.createdAt);
    }
  }

  protected setTab(tab: NotificationTab): void {
    this.activeTab.set(tab);
  }

  protected actorInitials(): string {
    return initials(this.context().actor);
  }

  @HostListener('window:keydown', ['$event'])
  protected onKeydown(event: KeyboardEvent): void {
    if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 'k') {
      event.preventDefault();
      this.openSearch();
    }
    if (event.key === 'Escape') {
      if (this.searchOpen()) this.closeSearch();
      this.trayOpen.set(false);
      this.accountOpen.set(false);
    }
  }

  @HostListener('document:mousedown', ['$event'])
  protected onDocumentMouseDown(event: MouseEvent): void {
    const target = event.target;
    if (!(target instanceof Node)) {
      return;
    }

    if (!this.host.nativeElement.contains(target)) {
      this.trayOpen.set(false);
      this.accountOpen.set(false);
      return;
    }

    const element = target instanceof Element ? target : target.parentElement;
    if (element?.closest('[data-notification-trigger], [data-notification-panel]')) {
      return;
    }

    this.trayOpen.set(false);
    this.accountOpen.set(false);
  }
}
