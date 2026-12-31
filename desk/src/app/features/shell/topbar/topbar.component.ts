import { Combobox, ComboboxPopup, ComboboxWidget } from '@angular/aria/combobox';
import { Listbox, Option } from '@angular/aria/listbox';
import { findErrorCode, findReference } from '../../../utils/helpers/reference.helper';
import { ChangeDetectionStrategy, Component, ElementRef, HostListener, computed, effect, inject, input, output, signal, viewChild } from '@angular/core';
import { Router } from '@angular/router';
import { BbDatetime, BbIcon, BbMenu, BbOverlay, initials, MenuChoice } from '@baobab/ui-angular';
import { BrowserAuth } from '../../../core/auth/browser-auth';

import { RequestContext, WorkspaceCatalog } from '../../../data-access/models/baobab-api.models';
import { APP_ROUTE, ASSISTANT_ROUTE, DESK_ROUTE, DEV_ROUTE, MODULE_ROUTE, TRACE_ROUTE } from '../../../utils/constants/routes.const';
import { AssistantService } from '../../assistant/assistant.service';
import { InboxItem, NotificationInboxService } from '../../../core/notifications/notification-inbox.service';
import { NotificationPreferencesService, cellState } from '../../../core/notifications/notification-preferences';
import { WorkProgressComponent } from '../work-progress/work-progress.component';
import { UsageService } from '../../../core/usage/usage.service';

type NotificationTab = 'all' | 'unread';

interface SearchResult {
  label: string;
  type: string;
  meta: string;
  route: string[];
  params?: Record<string, string>;
}

@Component({
  selector: 'app-topbar',
  imports: [Combobox, ComboboxPopup, ComboboxWidget, Listbox, Option, BbDatetime, BbIcon, BbMenu, WorkProgressComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './topbar.component.html'
})
export class TopbarComponent {
  private readonly router = inject(Router);
  private readonly auth = inject(BrowserAuth);
  private readonly overlays = inject(BbOverlay);
  protected async changePassword(): Promise<void> {
    await this.router.navigate(['/change-password'], { queryParams: { returnUrl: this.router.url } });
  }
  protected async signOut(): Promise<void> {
    // Signing out forgets the inbox and the assistant's status with the rest of the session (BrowserSession).
    try { await this.auth.logout(); }
    catch { this.overlays.showError('Signed out', 'The server could not end the session; it expires on its own.'); }
  }
  private readonly host = inject(ElementRef<HTMLElement>);
  private readonly assistant = inject(AssistantService);
  protected readonly inbox = inject(NotificationInboxService);
  /** Shown to anyone allowed to use the assistant; its page explains when it still needs setting up. */
  protected readonly showAssistant = computed(() => {
    const status = this.assistant.status();
    return !!status && status.site_enabled && (status.can_use || status.can_configure);
  });
  constructor() {
    effect(() => this.searchDialog()?.nativeElement.showModal());
    void this.assistant.loadStatus();
    this.inbox.ensureLoaded();
  }
  protected openAssistant(): void { void this.router.navigate(['/', DESK_ROUTE, ASSISTANT_ROUTE]); }

  readonly context = input.required<RequestContext>();
  readonly catalog = input<WorkspaceCatalog | null>(null);
  /** Builders see the development-mode badge; plain users have no use for it. */
  readonly builder = input(false);
  readonly realtimeState = input<'idle' | 'connecting' | 'connected'>('idle');
  readonly toggleSidebar = output<void>();

  protected readonly trayOpen = signal(false);
  protected readonly usesApps = signal(false);
  protected readonly searchOpen = signal(false);
  protected readonly searchQuery = signal('');
  private readonly searchDialog = viewChild<ElementRef<HTMLDialogElement>>('searchDialog');
  protected readonly activeTab = signal<NotificationTab>('all');
  protected readonly preferences = inject(NotificationPreferencesService);
  protected readonly settingsOpen = signal(false);
  protected readonly cellState = cellState;
  protected channelLabel(type: string): string {
    return this.preferences.preferences()?.channel_labels?.[type] ?? type;
  }
  protected readonly preferenceRows = computed(() => [
    { name: '', label: 'Everything', mandatory: false },
    ...(this.preferences.preferences()?.events ?? [])
  ]);
  private readonly usage = inject(UsageService);
  /** The types this person opens most, shown first when the search is empty and ranked first in matches. */
  private readonly mostUsed = computed((): SearchResult[] => this.usage.mine().map(type => ({
    label: type.label,
    type: 'Recent',
    meta: 'You open this often',
    route: ['/', DESK_ROUTE, APP_ROUTE, type.documentType]
  })));
  protected readonly searchResults = computed((): SearchResult[] => {
    const query = this.searchQuery().trim().toLowerCase();
    const reference = findReference(query) ?? findErrorCode(query);
    const traced: SearchResult[] = !reference ? [] :
      [{ label: reference, type: 'Trace', meta: 'Exceptions and activity', route: ['/', DESK_ROUTE, TRACE_ROUTE], params: { ref: reference } }];
    const catalog = this.catalog();
    const records: SearchResult[] = [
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

    const used = this.mostUsed();
    const usedRoutes = new Set(used.map(item => item.route.join('/')));
    const others = records.filter(item => !usedRoutes.has(item.route.join('/')));
    if (!query) {
      return [...used.slice(0, 6), ...others].slice(0, 8);
    }

    const matches = (item: SearchResult) => `${item.label} ${item.type} ${item.meta}`.toLowerCase().includes(query);
    return [...traced, ...used.filter(matches), ...others.filter(matches)].slice(0, 8);
  });
  protected readonly filteredNotifications = computed(() =>
    this.activeTab() === 'unread' ? this.inbox.items().filter(item => !item.read) : this.inbox.items());

  protected onToggleSidebar(): void {
    this.toggleSidebar.emit();
  }

  protected toggleTray(): void {
    this.settingsOpen.set(false);
    this.trayOpen.update(current => !current);
    if (this.trayOpen()) void this.inbox.load();
  }

  protected readonly accountChoices = computed<MenuChoice[]>(() => [
    { label: 'Change password', icon: 'key-round', run: () => this.changePassword() },
    { label: 'Apps you signed in to', icon: 'log-in', show: this.usesApps(), run: () => globalThis.location.assign('/sso/apps') },
    { label: 'Sign out', icon: 'log-out', run: () => this.signOut() }
  ]);

  protected accountOpened(): void {
    this.trayOpen.set(false);
    void this.auth.usesApps().then(uses => this.usesApps.set(uses));
  }

  protected openSearch(): void {
    this.usage.loadMine();
    this.searchOpen.set(true);
  }

  protected closeSearch(): void {
    this.searchDialog()?.nativeElement.close();
    this.searchOpen.set(false);
    this.searchQuery.set('');
  }

  protected openResult(result?: SearchResult): void {
    if (!result) return;
    this.closeSearch();
    void this.router.navigate(result.route, { queryParams: result.params });
  }

  protected open(item: InboxItem): void {
    void this.inbox.markRead(item);
    const link = item.link?.trim();
    if (!link) return;
    this.trayOpen.set(false);
    if (link.startsWith('/api/')) {
      // A server address such as an export's file: the browser downloads it with the session, Desk stays open.
      window.location.assign(link);
    } else if (link.startsWith('/') && !link.startsWith('//')) {
      void this.router.navigateByUrl(link);
    } else if (/^https?:\/\//i.test(link)) {
      window.open(link, '_blank', 'noopener');
    }
  }

  protected dismiss(item: InboxItem): void {
    void this.inbox.dismiss(item);
  }

  protected markAllRead(): void {
    void this.inbox.markAllRead();
  }

  protected toggleSettings(): void {
    const opening = !this.settingsOpen();
    this.settingsOpen.set(opening);
    if (opening) {
      this.preferences.load().catch(() => {
        this.settingsOpen.set(false);
        this.overlays.showError('Notification settings', 'Your notification settings could not be loaded.');
      });
    }
  }

  protected togglePreference(event: string, channel: string): void {
    this.preferences.toggle(event, channel).catch(() =>
      this.overlays.showError('Notification settings', 'The change was not saved.'));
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
      return;
    }

    const element = target instanceof Element ? target : target.parentElement;
    if (element?.closest('[data-notification-trigger], [data-notification-panel]')) {
      return;
    }

    this.trayOpen.set(false);
  }
}
