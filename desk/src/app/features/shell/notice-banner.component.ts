import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { RouterLink } from '@angular/router';
import { BbIcon } from '@baobab/ui-angular';

import { BannerItem, BannerService } from '../../core/notifications/banner.service';
import { WorkspaceSettingsService } from '../../core/settings/workspace-settings.service';
import { ANNOUNCEMENTS_ROUTE, DESK_ROUTE } from '../../utils/constants/routes.const';

/**
 * The lines at the top of Desk: maintenance (System Settings; cannot be closed while it lasts), then the
 * announcements sent to this person, the newest three with warnings first, and how many more there are.
 */
@Component({
  selector: 'app-notice-banner',
  imports: [BbIcon, RouterLink],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (notice()?.maintenance) {
      <div role="status" class="flex items-center gap-2 border-b border-amber-300 bg-amber-50 px-4 py-2 text-sm text-amber-900">
        <bb-icon name="wrench" [size]="14" />
        <span><b>Maintenance:</b> {{ notice()?.maintenance_message || 'Changes are paused. You can still look things up.' }}</span>
      </div>
    }
    @for (item of banners.items(); track item.name) {
      <div role="status" class="flex items-center gap-2 border-b px-4 py-2 text-sm" [class]="tone(item)">
        <bb-icon name="info" [size]="14" />
        <a class="min-w-0 flex-1 truncate hover:underline" [routerLink]="link" [title]="item.message ?? item.title ?? ''">
          <b>{{ item.title }}</b>
          @if (item.message && item.message !== item.title) { <span class="opacity-80"> · {{ item.message }}</span> }
        </a>
        <button type="button" class="rounded p-1 hover:bg-black/5" title="Close" aria-label="Close the announcement"
          (click)="banners.close(item)"><bb-icon name="x" [size]="14" /></button>
      </div>
    }
    @if (more() > 0) {
      <a [routerLink]="link" class="block border-b border-sky-200 bg-sky-50 px-4 py-1 text-xs font-medium text-sky-900 hover:underline">
        {{ more() }} more {{ more() === 1 ? 'announcement' : 'announcements' }}
      </a>
    }
  `
})
export class NoticeBannerComponent {
  protected readonly notice = inject(WorkspaceSettingsService).notice;
  protected readonly banners = inject(BannerService);
  protected readonly link = ['/', DESK_ROUTE, ANNOUNCEMENTS_ROUTE];
  protected readonly more = computed(() => this.banners.count() - this.banners.items().length);

  constructor() {
    void this.banners.load();
  }

  protected tone(item: BannerItem): string {
    return item.priority?.toUpperCase() === 'HIGH'
      ? 'border-amber-300 bg-amber-50 text-amber-900'
      : 'border-sky-200 bg-sky-50 text-sky-900';
  }
}
