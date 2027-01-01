import { ChangeDetectionStrategy, Component, effect, inject, input, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { finalize } from 'rxjs';
import { BbDatetime, BbIcon } from '@baobab/ui-angular';
import { BotChoice, BotRunRow, BotsService, runStateClass } from './bots.service';

/** Bot runs about one record, beside its form, with Run now for the bots that name its document type. */
@Component({
  selector: 'app-document-bots',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [BbIcon, BbDatetime, RouterLink],
  template: `
    @if (bots().length) {
      <div class="flex flex-wrap items-center gap-1.5 border-b border-border px-4 py-2.5">
        <span class="text-[11px] font-medium text-muted-foreground">Run now</span>
        @for (bot of bots(); track bot.name) {
          <button type="button" [disabled]="busy()" (click)="start(bot)" [title]="'Run now: ' + (bot.description || bot.name)" class="bb-btn">
            <bb-icon name="play" [size]="11" class="text-brand"></bb-icon>{{ bot.name }}</button>
        }
      </div>
    }
    <div class="flex-1 overflow-y-auto divide-y divide-border">
      @for (run of runs(); track run.id) {
        <a class="flex items-start gap-2.5 px-4 py-3 hover:bg-accent" [routerLink]="['/desk/documents/BotRun', run.id]">
          <bb-icon name="bot" [size]="16" class="mt-0.5 text-brand"></bb-icon>
          <div class="min-w-0 flex-1">
            <div class="flex flex-wrap items-center gap-1.5">
              <span class="text-[11px] font-semibold text-foreground">{{ run.id }}</span>
              <span class="rounded-md px-1.5 py-0.5 text-[10px] font-medium" [class]="stateClass(run.state)">{{ run.state }}</span>
              @if (files().get(run.recordId); as count) {
                <span class="inline-flex items-center gap-0.5 text-[10px] text-muted-foreground" [title]="count + (count === 1 ? ' file' : ' files')">
                  <bb-icon name="paperclip" [size]="11"></bb-icon>{{ count }}</span>
              }
            </div>
            <p class="mt-0.5 text-xs text-foreground">{{ botNames().get(run.bot) ?? 'A removed bot' }}</p>
            @if (run.startedAt) { <p class="mt-1 text-[10px] text-muted-foreground"><bb-datetime [value]="run.startedAt" /></p> }
            @if (run.reason) { <p class="mt-1 text-xs text-muted-foreground">{{ run.reason }}</p> }
          </div>
        </a>
      } @empty {
        <p class="px-4 py-6 text-sm text-muted-foreground">{{ loading() ? 'Loading runs...' : 'No bot has worked on this record.' }}</p>
      }
      @if (error()) { <p role="alert" class="px-4 py-3 text-xs text-warning">{{ error() }}</p> }
    </div>
  `
})
export class DocumentBotsComponent {
  private readonly api = inject(BotsService);
  readonly documentType = input<string | null>(null);
  readonly documentName = input<string | null>(null);
  /** Bump to reload, for example from the panel's refresh button. */
  readonly refresh = input(0);

  protected readonly runs = signal<BotRunRow[]>([]);
  protected readonly bots = signal<BotChoice[]>([]);
  protected readonly botNames = signal(new Map<string, string>());
  protected readonly files = signal(new Map<string, number>());
  protected readonly loading = signal(false);
  protected readonly busy = signal(false);
  protected readonly error = signal<string | null>(null);

  constructor() {
    effect(() => {
      this.refresh();
      const type = this.documentType(), name = this.documentName();
      if (type && name && this.api.canRead()) this.load(type, name);
    });
  }

  protected stateClass(state: string) { return runStateClass(state); }

  protected start(bot: BotChoice): void {
    const type = this.documentType(), name = this.documentName();
    if (!type || !name) return;
    this.busy.set(true);
    this.error.set(null);
    this.api.start(bot.name, type, name).pipe(finalize(() => this.busy.set(false))).subscribe({
      next: () => this.load(type, name),
      error: failure => this.error.set(failure?.error?.detail ?? 'The bot could not be started.')
    });
  }

  private load(type: string, name: string): void {
    this.loading.set(true);
    this.error.set(null);
    this.api.runsFor(type, name).pipe(finalize(() => this.loading.set(false))).subscribe({
      next: runs => {
        this.runs.set(runs);
        this.api.fileCounts(runs.map(run => run.recordId)).subscribe({ next: counts => this.files.set(counts), error: () => this.files.set(new Map()) });
      },
      error: () => this.runs.set([])
    });
    this.api.allBots().subscribe({
      next: all => {
        this.botNames.set(new Map(all.map(bot => [bot.choice.id, bot.choice.name])));
        this.bots.set(all.filter(bot => bot.on && bot.documents.includes(type)).map(bot => bot.choice));
      },
      error: () => this.bots.set([])
    });
  }
}
