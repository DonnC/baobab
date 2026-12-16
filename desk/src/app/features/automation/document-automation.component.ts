import { ChangeDetectionStrategy, Component, effect, inject, input, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { finalize } from 'rxjs';
import { IconComponent } from '../../shared/ui/icon/icon.component';
import { Datetime } from '../../shared/ui/datetime/datetime';
import { AutomationBot, AutomationService, AutomationSummary, runStateClass } from './automation.service';

/** The bot runs about one document, shown beside its form, with pause, resume and stop for operators. */
@Component({
  selector: 'app-document-automation',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [IconComponent, Datetime, RouterLink],
  template: `
    @if (bots().length) {
      <div class="flex flex-wrap gap-1.5 border-b border-border px-4 py-2.5">
        @for (bot of bots(); track bot.name) {
          <button type="button" [disabled]="busy()" (click)="start(bot)" [title]="bot.description || ('Run ' + (bot.title || bot.name) + ' on this record')"
            class="inline-flex items-center gap-1.5 rounded-md border border-border px-2 py-1 text-[11px] font-medium hover:bg-accent disabled:opacity-40">
            <app-icon name="play" [size]="11" class="text-brand"></app-icon>{{ bot.title || bot.name }}</button>
        }
      </div>
    }
    <div class="flex-1 overflow-y-auto divide-y divide-border">
      @for (run of runs(); track run.id) {
        <article class="px-4 py-3">
          <div class="flex items-start gap-2.5">
            <app-icon name="bot" [size]="16" class="mt-0.5 text-brand"></app-icon>
            <div class="min-w-0 flex-1">
              <div class="flex flex-wrap items-center gap-1.5">
                <span class="text-[11px] font-semibold text-foreground">{{ run.workflow }}</span>
                <span class="rounded-md px-1.5 py-0.5 text-[10px] font-medium" [class]="stateClass(run.state)">{{ run.state }}</span>
              </div>
              <p class="mt-1 text-[10px] text-muted-foreground">Step {{ run.node }} &middot; <app-datetime [value]="run.updatedAt" /></p>
              @if (run.reason) { <p class="mt-1 text-xs text-warning">{{ run.reason }}</p> }
            </div>
            <div class="flex items-center gap-0.5">
              @if (api.access().operate && !terminal(run.state)) {
                @if (run.state === 'PAUSED') {
                  <button type="button" title="Resume" aria-label="Resume run" [disabled]="busy()" (click)="control(run, 'RUN')"
                    class="flex h-6 w-6 items-center justify-center rounded-md text-muted-foreground hover:bg-accent hover:text-foreground disabled:opacity-40">
                    <app-icon name="play" [size]="12"></app-icon></button>
                } @else {
                  <button type="button" title="Pause" aria-label="Pause run" [disabled]="busy()" (click)="control(run, 'PAUSE')"
                    class="flex h-6 w-6 items-center justify-center rounded-md text-muted-foreground hover:bg-accent hover:text-foreground disabled:opacity-40">
                    <app-icon name="pause" [size]="12"></app-icon></button>
                }
                <button type="button" title="Stop" aria-label="Stop run" [disabled]="busy()" (click)="control(run, 'STOP')"
                  class="flex h-6 w-6 items-center justify-center rounded-md text-muted-foreground hover:bg-accent hover:text-destructive disabled:opacity-40">
                  <app-icon name="square" [size]="12"></app-icon></button>
              }
              <a [routerLink]="['/desk/automation']" [queryParams]="{ run: run.id }" title="Open run" aria-label="Open run"
                class="flex h-6 w-6 items-center justify-center rounded-md text-muted-foreground hover:bg-accent hover:text-foreground">
                <app-icon name="external-link" [size]="12"></app-icon></a>
            </div>
          </div>
        </article>
      } @empty {
        <p class="px-4 py-6 text-sm text-muted-foreground">{{ loading() ? 'Loading runs...' : 'No bot has worked on this record.' }}</p>
      }
      @if (error()) { <p role="alert" class="px-4 py-3 text-xs text-warning">{{ error() }}</p> }
    </div>
  `
})
export class DocumentAutomationComponent {
  protected readonly api = inject(AutomationService);
  readonly documentType = input<string | null>(null);
  readonly documentName = input<string | null>(null);
  /** Bump to reload, for example from the panel's refresh button. */
  readonly refresh = input(0);

  protected readonly runs = signal<AutomationSummary[]>([]);
  /** Bots that declare they work on this document type, to start from here. */
  protected readonly bots = signal<AutomationBot[]>([]);
  protected readonly loading = signal(false);
  protected readonly busy = signal(false);
  protected readonly error = signal<string | null>(null);

  constructor() {
    effect(() => {
      this.refresh();
      const type = this.documentType(), name = this.documentName();
      if (type && name && this.api.access().read) this.load(type, name);
    });
  }

  protected stateClass(state: string) { return runStateClass(state); }

  protected terminal(state: string) { return ['COMPLETED', 'FAILED', 'STOPPED'].includes(state); }

  protected control(run: AutomationSummary, control: 'PAUSE' | 'RUN' | 'STOP'): void {
    this.busy.set(true);
    this.api.action(run.id, `control/${control}`).pipe(finalize(() => this.busy.set(false))).subscribe({
      next: updated => this.runs.update(current => current.map(item =>
        item.id === run.id ? { ...item, state: updated.state, node: updated.node, reason: updated.reason } : item)),
      error: failure => this.error.set(failure?.error?.detail ?? 'The run could not be changed.')
    });
  }

  protected start(bot: AutomationBot): void {
    const type = this.documentType(), name = this.documentName();
    if (!type || !name) return;
    this.busy.set(true);
    this.error.set(null);
    this.api.startFor(bot.name, type, name).pipe(finalize(() => this.busy.set(false))).subscribe({
      next: () => this.load(type, name),
      error: failure => this.error.set(failure?.error?.detail ?? 'The bot could not be started.')
    });
  }

  private load(type: string, name: string): void {
    this.loading.set(true);
    this.error.set(null);
    this.api.forDocument(type, name).pipe(finalize(() => this.loading.set(false))).subscribe({
      next: runs => this.runs.set(runs),
      error: () => this.runs.set([])
    });
    this.api.bots('', type).subscribe({ next: bots => this.bots.set(bots), error: () => this.bots.set([]) });
  }
}
