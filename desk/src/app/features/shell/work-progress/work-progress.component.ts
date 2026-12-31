import { ChangeDetectionStrategy, Component, DestroyRef, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { BbIcon } from '@baobab/ui-angular';
import { filter } from 'rxjs';
import { PROGRESS_CATEGORY, RealtimeService } from '../../../core/realtime/realtime.service';
import { WorkProgress, amount, readProgress } from './work-progress';

/** How long finished work stays in the list. */
const DONE_SHOWN_MS = 8000;

/**
 * The person's own long work in progress (imports, exports, app work using Baobab.progress), live from the WebSocket.
 * Hidden when nothing runs; finished work leaves after a few seconds, stopped work stays until dismissed.
 */
@Component({
  selector: 'app-work-progress',
  imports: [BbIcon],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (items().length) {
    <div class="relative">
      <button type="button" (click)="open.set(!open())" data-work-progress
        class="relative flex h-8 w-8 items-center justify-center rounded-md text-muted-foreground transition-colors hover:bg-accent hover:text-foreground"
        [class.bg-accent]="open()" [title]="title()">
        <bb-icon [name]="failed() ? 'triangle-alert' : 'loader'" [size]="16" [class.animate-spin]="running() > 0 && !failed()"></bb-icon>
        <span class="sr-only">{{ title() }}</span>
        @if (running() > 0) {
        <span class="absolute -right-0.5 -top-0.5 flex h-4 min-w-4 items-center justify-center rounded-full bg-primary px-1 text-[10px] font-semibold leading-none text-primary-foreground">{{ running() }}</span>
        }
      </button>
      @if (open()) {
      <div class="absolute right-0 top-10 z-50 w-80 rounded-lg border border-border bg-popover p-2 shadow-lg" role="region" aria-label="Work in progress">
        @for (work of items(); track work.key) {
        <div class="rounded-md px-2 py-2">
          <div class="flex items-center justify-between gap-2 text-sm">
            <span class="truncate" [class.text-red-600]="work.state === 'FAILED'">{{ work.message || work.key }}</span>
            @if (work.state === 'FAILED') {
            <button type="button" class="text-xs text-muted-foreground hover:text-foreground" (click)="dismiss(work.key)">Dismiss</button>
            } @else {
            <span class="shrink-0 text-xs text-muted-foreground">{{ amount(work) }}</span>
            }
          </div>
          @if (work.state === 'RUNNING' && work.percent >= 0) {
          <div class="mt-1.5 h-1.5 overflow-hidden rounded-full bg-muted" role="progressbar" [attr.aria-valuenow]="work.percent" aria-valuemin="0" aria-valuemax="100">
            <div class="h-full rounded-full bg-primary transition-all" [style.width.%]="work.percent"></div>
          </div>
          }
        </div>
        }
      </div>
      }
    </div>
    }
  `,
})
export class WorkProgressComponent {
  private readonly destroyRef = inject(DestroyRef);
  private readonly works = signal<ReadonlyMap<string, WorkProgress>>(new Map());
  private readonly timers = new Map<string, ReturnType<typeof setTimeout>>();
  readonly open = signal(false);
  readonly items = computed(() => [...this.works().values()]);
  readonly running = computed(() => this.items().filter(work => work.state === 'RUNNING').length);
  readonly failed = computed(() => this.items().some(work => work.state === 'FAILED'));
  readonly title = computed(() => this.failed() ? 'Some work stopped' : `${this.running()} in progress`);
  readonly amount = amount;

  constructor() {
    inject(RealtimeService).documentEvents$.pipe(
      filter(message => message.category === PROGRESS_CATEGORY),
      takeUntilDestroyed()
    ).subscribe(message => {
      const work = readProgress(message.payload);
      if (work) this.update(work);
    });
    this.destroyRef.onDestroy(() => this.timers.forEach(timer => clearTimeout(timer)));
  }

  update(work: WorkProgress): void {
    clearTimeout(this.timers.get(work.key));
    this.timers.delete(work.key);
    this.works.update(current => new Map(current).set(work.key, work));
    if (work.state === 'DONE') this.timers.set(work.key, setTimeout(() => this.dismiss(work.key), DONE_SHOWN_MS));
  }

  dismiss(key: string): void {
    clearTimeout(this.timers.get(key));
    this.timers.delete(key);
    this.works.update(current => {
      const next = new Map(current);
      next.delete(key);
      return next;
    });
    if (!this.works().size) this.open.set(false);
  }
}
