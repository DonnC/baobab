import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { Router } from '@angular/router';
import { BbDialog, BbIcon } from '@baobab/ui-angular';

import { PopupItem, PopupService } from '../../core/notifications/popup.service';

/**
 * Pop-up notices over Desk, one at a time, asked for once when Desk opens. One that needs acknowledgement has no
 * close button and ignores Escape: it ends with "I've read this" or Remind me later.
 */
@Component({
  selector: 'app-notice-popup',
  imports: [BbDialog, BbIcon],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @for (item of shown(); track item.name) {
      <bb-dialog [title]="item.title || 'Notice'" size="md" [closable]="!item.needs_acknowledgement" (closed)="closed(item)">
        <div class="flex gap-3">
          <span class="mt-0.5 shrink-0" [class]="warning(item) ? 'text-amber-600' : 'text-sky-600'">
            <bb-icon name="info" [size]="18" />
          </span>
          @if (item.body) {
            <div class="min-w-0 text-sm [&_a]:underline [&_ol]:list-decimal [&_ol]:pl-5 [&_p]:mb-2 [&_ul]:list-disc [&_ul]:pl-5" [innerHTML]="item.body"></div>
          } @else {
            <p class="min-w-0 whitespace-pre-line text-sm">{{ item.message }}</p>
          }
        </div>
        <button type="button" bbDialogActions class="bb-btn bb-btn-ghost" [disabled]="popups.busy()" (click)="popups.remindLater(item)">
          Remind me later
        </button>
        @if (item.action_label && item.link) {
          <button type="button" bbDialogActions class="bb-btn" [disabled]="popups.busy()" (click)="open(item)">{{ item.action_label }}</button>
        }
        @if (item.needs_acknowledgement) {
          <button type="button" bbDialogActions class="bb-btn bb-btn-primary" [disabled]="popups.busy()" (click)="popups.acknowledge(item)">
            I've read this
          </button>
        } @else {
          <button type="button" bbDialogActions class="bb-btn bb-btn-primary" [disabled]="popups.busy()" (click)="popups.close(item)">Close</button>
        }
      </bb-dialog>
    }
  `
})
export class NoticePopupComponent {
  protected readonly popups = inject(PopupService);
  private readonly router = inject(Router);
  /** The pop-up showing now, as a list so the window is made anew for each one. */
  protected readonly shown = computed(() => {
    const item = this.popups.current();
    return item ? [item] : [];
  });

  constructor() {
    void this.popups.load();
  }

  protected warning(item: PopupItem): boolean {
    return item.priority?.toUpperCase() === 'HIGH';
  }

  /** Escape or the close button: the same as Close. */
  protected closed(item: PopupItem): void {
    if (!item.needs_acknowledgement && this.popups.current()?.name === item.name) void this.popups.close(item);
  }

  /** Opens the button's page. A notice that needs acknowledgement stays until confirmed; others count as read. */
  protected async open(item: PopupItem): Promise<void> {
    if (!item.needs_acknowledgement) await this.popups.close(item);
    else await this.popups.remindLater(item);
    if (item.link?.startsWith('/')) await this.router.navigateByUrl(item.link);
  }
}
