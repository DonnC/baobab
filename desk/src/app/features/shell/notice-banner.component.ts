import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { BbIcon } from '@baobab/ui-angular';

import { WorkspaceSettingsService } from '../../core/settings/workspace-settings.service';

const DISMISSED = 'baobab.announcement.dismissed';

/**
 * The line at the top of Desk from System Settings → Announcement: maintenance (cannot be closed while it lasts) and
 * the announcement for everyone (closed for this browser tab until the message changes).
 */
@Component({
  selector: 'app-notice-banner',
  imports: [BbIcon],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (notice()?.maintenance) {
      <div role="status" class="flex items-center gap-2 border-b border-amber-300 bg-amber-50 px-4 py-2 text-sm text-amber-900">
        <bb-icon name="wrench" [size]="14" />
        <span><b>Maintenance:</b> {{ notice()?.maintenance_message || 'Changes are paused. You can still look things up.' }}</span>
      </div>
    }
    @if (announcement(); as shown) {
      <div role="status" class="flex items-center gap-2 border-b px-4 py-2 text-sm"
        [class]="shown.level === 'Warning' ? 'border-amber-300 bg-amber-50 text-amber-900' : 'border-sky-200 bg-sky-50 text-sky-900'">
        <bb-icon name="info" [size]="14" />
        <span class="min-w-0 flex-1 whitespace-pre-line">{{ shown.message }}</span>
        <button type="button" class="rounded p-1 hover:bg-black/5" title="Close" aria-label="Close the announcement"
          (click)="dismiss(shown.message)"><bb-icon name="x" [size]="14" /></button>
      </div>
    }
  `
})
export class NoticeBannerComponent {
  protected readonly notice = inject(WorkspaceSettingsService).notice;
  private readonly dismissed = signal(sessionStorage.getItem(DISMISSED));
  protected readonly announcement = computed(() => {
    const shown = this.notice()?.announcement;
    return shown && shown.message !== this.dismissed() ? shown : null;
  });

  protected dismiss(message: string): void {
    sessionStorage.setItem(DISMISSED, message);
    this.dismissed.set(message);
  }
}
