import { ChangeDetectionStrategy, Component, computed, inject, input, output, signal } from '@angular/core';
import { firstValueFrom } from 'rxjs';
import { BbIcon, BbOverlay } from '@baobab/ui-angular';
import { FinalDocumentService } from './final-document.service';

/**
 * The list's Submit and Cancel for final documents: on the rows ticked, or else on every record the list's filters
 * match, in a background job, so a filtered list of hundreds submits as easily as one. Each record is checked on its own.
 */
@Component({
  selector: 'app-final-bulk-menu',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [BbIcon],
  template: `
    <div class="relative">
      <button type="button" (click)="open.set(!open())" [attr.aria-expanded]="open()" title="Submit or cancel" aria-label="Submit or cancel"
        class="flex h-8 w-8 items-center justify-center rounded-md text-muted-foreground transition-colors hover:bg-accent hover:text-foreground">
        <bb-icon name="lock" [size]="16"></bb-icon>
      </button>
      @if (open()) {
      <div class="absolute right-0 top-10 z-20 w-72 space-y-3 rounded-lg border border-border bg-card p-3 shadow-lg">
        <p class="text-xs font-semibold text-foreground">{{ scopeTitle() }}</p>
        <button type="button" (click)="submitAll()" [disabled]="busy()"
          class="w-full rounded-md bg-primary px-3 py-2 text-xs font-semibold text-primary-foreground disabled:opacity-50">Submit drafts</button>
        <div class="space-y-2 border-t border-border pt-3">
          <textarea [value]="reason()" (input)="reason.set($any($event.target).value)" rows="2" maxlength="1000"
            placeholder="Why they are cancelled" aria-label="Why they are cancelled"
            class="w-full rounded-md border border-border bg-background px-2 py-1 text-xs"></textarea>
          <button type="button" (click)="cancelAll()" [disabled]="busy() || !reason().trim()"
            class="w-full rounded-md border border-red-300 px-3 py-2 text-xs font-semibold text-red-700 hover:bg-red-50 disabled:opacity-50">Cancel submitted</button>
        </div>
      </div>
      }
    </div>
  `
})
export class FinalBulkMenuComponent {
  readonly documentType = input.required<string>();
  readonly label = input.required<string>();
  /** The list's filters in the server's format. */
  readonly filters = input.required<unknown[]>();
  readonly filtered = input(false);
  /** Names of the rows ticked in the list; when any, the actions reach only them. */
  readonly ticked = input<string[]>([]);
  /** A job started; the list clears its ticks. */
  readonly started = output<void>();
  protected readonly scopeTitle = computed(() => this.ticked().length
    ? `${this.ticked().length} ticked ${this.ticked().length === 1 ? 'record' : 'records'}`
    : this.filtered() ? 'Records matching this list' : 'All records');
  /** The ticked rows by name, else the list's own filters. */
  private readonly scope = computed(() => this.ticked().length ? [['name', 'in', this.ticked()]] : this.filters());

  protected readonly open = signal(false);
  protected readonly busy = signal(false);
  protected readonly reason = signal('');
  private readonly service = inject(FinalDocumentService);
  private readonly overlay = inject(BbOverlay);

  protected async submitAll(): Promise<void> {
    const which = this.ticked().length ? `the ticked ${this.label()} drafts` : `every ${this.label()} draft${this.filtered() ? ' matching this list' : ''}`;
    if (!await firstValueFrom(this.overlay.confirm(`Submit ${which}? Submitted records can't be changed.`, 'Submit drafts'))) return;
    await this.start(() => this.service.submitAll(this.documentType(), this.scope()), 'Submitting');
  }

  protected async cancelAll(): Promise<void> {
    const which = this.ticked().length ? `the ticked submitted ${this.label()} records` : `every submitted ${this.label()}${this.filtered() ? ' matching this list' : ''}`;
    if (!await firstValueFrom(this.overlay.confirm(`Cancel ${which}?`, 'Cancel submitted'))) return;
    await this.start(() => this.service.cancelAll(this.documentType(), this.scope(), this.reason().trim()), 'Cancelling');
  }

  private async start(run: () => ReturnType<FinalDocumentService['submitAll']>, doing: string): Promise<void> {
    this.busy.set(true);
    try {
      await firstValueFrom(run());
      this.open.set(false);
      this.reason.set('');
      this.started.emit();
      this.overlay.showInfo(`${doing} in the background`, 'Background Jobs shows how many moved and how many were refused.');
    } catch (error) {
      const detail = (error as { error?: { detail?: string } })?.error?.detail;
      this.overlay.showInfo('Not started', detail ?? 'Try again.');
    } finally {
      this.busy.set(false);
    }
  }
}
