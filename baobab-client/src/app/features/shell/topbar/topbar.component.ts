import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, computed, input, output, signal } from '@angular/core';

import { RealtimeMessage, RequestContext } from '../../../data-access/models/baobab-api.models';
import { IconComponent } from '../../../shared/ui/icon/icon.component';

type NotificationTab = 'all' | 'mentions' | 'assigned' | 'alerts';

@Component({
  selector: 'app-topbar',
  imports: [DatePipe, IconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './topbar.component.html'
})
export class TopbarComponent {
  readonly context = input.required<RequestContext>();
  readonly notifications = input<RealtimeMessage[]>([]);
  readonly realtimeState = input<'idle' | 'connecting' | 'connected'>('idle');
  readonly dismissNotification = output<string>();
  readonly toggleSidebar = output<void>();

  protected readonly trayOpen = signal(false);
  protected readonly activeTab = signal<NotificationTab>('all');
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
    this.trayOpen.update(current => !current);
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
    return this.context()
      .actor.split(/[\s@._-]+/)
      .filter(Boolean)
      .slice(0, 2)
      .map(part => part[0]?.toUpperCase() ?? '')
      .join('');
  }
}
