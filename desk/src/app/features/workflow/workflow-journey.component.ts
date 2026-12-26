import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { DatePipe } from '@angular/common';
import { BbIcon } from '@baobab/ui-angular';
import { FeedBadge, FeedEntryComponent } from '../../shared/ui/feed-entry/feed-entry.component';

import { WorkflowDecision, WorkflowJourney, WorkflowService, WorkflowStatus } from './workflow.service';

interface Entry { decision: WorkflowDecision; state: string; }
interface Tone { text: string; badge: FeedBadge; }

const TONES: Record<string, Tone> = {
  approve: { text: 'text-success', badge: { icon: 'check', class: 'bg-success text-white' } },
  reject: { text: 'text-destructive', badge: { icon: 'x', class: 'bg-destructive text-white' } },
  return: { text: 'text-warning', badge: { icon: 'chevron-left', class: 'bg-warning text-white' } },
  move: { text: 'text-foreground', badge: { icon: 'arrow-right', class: 'bg-muted-foreground text-white' } },
  hold: { text: 'text-muted-foreground', badge: { icon: 'pause', class: 'bg-muted-foreground text-white' } },
  release: { text: 'text-foreground', badge: { icon: 'play', class: 'bg-brand text-white' } },
  reassign: { text: 'text-foreground', badge: { icon: 'user', class: 'bg-brand text-white' } },
  remind: { text: 'text-muted-foreground', badge: { icon: 'bell', class: 'bg-muted-foreground text-white' } },
  overdue: { text: 'text-destructive', badge: { icon: 'timer', class: 'bg-destructive text-white' } },
  escalate: { text: 'text-warning', badge: { icon: 'users', class: 'bg-warning text-white' } }
};

/**
 * The Approval tab of the side panel: who the request waits for now, then every decision newest first, with the
 * person, what they did, where, when and their reason. It names people and groups, never rounds or levels. It loads
 * when the tab opens and again after the record moves.
 */
@Component({
  selector: 'app-workflow-journey',
  imports: [DatePipe, BbIcon, FeedEntryComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="flex flex-1 flex-col gap-4 overflow-y-auto p-4">
      @if (status(); as now) {
        <section class="rounded-lg border border-border bg-muted/40 p-3">
          @if (now.kind === 'final') {
            <div class="flex items-center gap-3">
              <span class="flex h-9 w-9 shrink-0 items-center justify-center rounded-full"
                [class]="now.outcome === 'rejected' ? 'bg-destructive/15 text-destructive' : 'bg-success/15 text-success'">
                <bb-icon [name]="now.outcome === 'rejected' ? 'x' : 'check'" [size]="18"></bb-icon>
              </span>
              <div class="min-w-0">
                <p class="text-sm font-medium text-foreground">{{ now.state }}</p>
                @if (now.since) { <p class="text-xs text-muted-foreground" [title]="(now.since | date: 'd MMM y, HH:mm') ?? ''">{{ now.since | date: 'd MMM y, HH:mm' }}</p> }
              </div>
            </div>
          } @else {
            <div class="flex items-start gap-3">
              <span class="flex h-9 w-9 shrink-0 items-center justify-center rounded-full bg-brand/15 text-brand" aria-hidden="true">
                <bb-icon [name]="now.needed.length === 1 && now.needed[0].need === 1 && !isGroup(now.needed[0].who) ? 'user' : 'users'" [size]="16"></bb-icon>
              </span>
              <div class="min-w-0 flex-1">
                <p class="text-xs text-muted-foreground">{{ now.state }}</p>
                <p class="text-sm font-medium text-foreground">Waiting for {{ waitingFor(now) }}</p>
                @for (need of now.needed; track need.who) {
                  <div class="mt-1.5 flex items-center gap-2 text-xs text-muted-foreground">
                    <span class="h-1.5 w-16 overflow-hidden rounded-full bg-muted">
                      <span class="block h-full rounded-full bg-brand" [style.width.%]="need.need ? (100 * need.done / need.need) : 0"></span>
                    </span>
                    {{ need.done }} of {{ need.need }} approved@if (now.needed.length > 1) { · {{ need.who }} }
                  </div>
                }
                <p class="mt-1.5 text-xs text-muted-foreground">
                  @if (now.since) { <span [title]="(now.since | date: 'd MMM y, HH:mm') ?? ''">{{ waited(now.since) }}</span> }
                  @if (now.due) { · <span [class.text-destructive]="overdue(now.due)">{{ overdue(now.due) ? 'overdue since' : 'due' }} {{ now.due | date: 'd MMM y, HH:mm' }}</span> }
                </p>
                @if (overlapping(now)) {
                  <p class="mt-1.5 text-xs text-foreground">Each group shows enough approvals, but one person counts only once even when
                    they belong to more than one group. Another person still has to approve.</p>
                }
                @if (now.why) { <p class="mt-1.5 text-xs text-foreground">{{ now.why }}</p> }
                @if (now.on_behalf_of) { <p class="mt-1.5 text-xs text-foreground">You decide for {{ now.on_behalf_of }}; it counts as their decision.</p> }
              </div>
            </div>
          }
        </section>
      }

      @if (journey(); as data) {
        @if (entries().length) {
          <ol class="space-y-4">
            @for (entry of entries(); track entry.decision.at + entry.decision.by) {
              <li>
                <app-feed-entry [actor]="actor(entry.decision)" [label]="who(entry.decision)"
                  [action]="entry.decision.action" [actionClass]="tone(entry.decision).text" [context]="entry.state"
                  [at]="entry.decision.at" [badge]="tone(entry.decision).badge">
                  @if (entry.decision.reason) {
                    <p class="rounded-md bg-muted/60 px-2.5 py-1.5 text-xs text-foreground">{{ entry.decision.reason }}</p>
                  }
                </app-feed-entry>
              </li>
            }
          </ol>
        } @else {
          <p class="text-xs text-muted-foreground">No decisions yet.</p>
        }
        @if (data.more) {
          <button type="button" class="bb-btn self-start" (click)="more()">Show earlier</button>
        }
      } @else {
        <p class="text-xs text-muted-foreground">Loading…</p>
      }
    </div>
  `
})
export class WorkflowJourneyComponent {
  private readonly workflows = inject(WorkflowService);
  readonly documentType = input.required<string>();
  readonly name = input.required<string>();
  readonly status = input<WorkflowStatus | null>(null);
  /** Bumped by the panel's refresh button. */
  readonly refresh = input(0);
  protected readonly journey = signal<WorkflowJourney | null>(null);
  private page = 0;

  /** Every decision, newest first, with the state it was made at. */
  protected readonly entries = computed<Entry[]>(() => {
    const entries: Entry[] = [];
    for (const step of this.journey()?.steps ?? [])
      for (const decision of step.decisions) entries.push({ decision, state: step.state });
    return entries.sort((a, b) => b.decision.at.localeCompare(a.decision.at));
  });

  constructor() {
    // A move changes the status; the refresh button bumps refresh. Either reloads from the first page.
    effect(() => {
      this.status();
      this.refresh();
      untracked(() => { this.page = 0; this.load(); });
    });
  }

  protected tone(decision: WorkflowDecision): Tone {
    return TONES[decision.decision] ?? TONES['move'];
  }

  /** "Baobab" for the timer; "Ann for Bob" when a delegate decided. */
  protected who(decision: WorkflowDecision): string {
    const person = decision.by === 'system' ? 'Baobab' : decision.name || decision.by;
    return decision.acted_by ? `${decision.acted_by} for ${person}` : person;
  }

  protected actor(decision: WorkflowDecision): string {
    return decision.acted_by || (decision.by === 'system' ? 'Baobab' : decision.name || decision.by);
  }

  protected isGroup(who: string): boolean {
    return !who.includes('@');
  }

  protected waitingFor(status: WorkflowStatus): string {
    if (!status.needed.length) return 'the next step';
    return status.needed.map(need => need.who).join(' and ');
  }

  /** Every group shows enough approvals, yet the step still waits: someone counted in two groups counts once. */
  protected overlapping(status: WorkflowStatus): boolean {
    return status.needed.length > 1 && status.needed.every(need => need.done >= need.need) && !status.outcome && status.status !== 'Done';
  }

  protected waited(since: string): string {
    const minutes = Math.max(0, Math.round((Date.now() - Date.parse(since)) / 60000));
    if (Number.isNaN(minutes)) return '';
    const span = minutes < 60 ? `${minutes} min` : minutes < 2880 ? `${Math.round(minutes / 60)} h` : `${Math.round(minutes / 1440)} days`;
    return `Waiting ${span}`;
  }

  protected overdue(due: string): boolean {
    return Date.parse(due) < Date.now();
  }

  protected more(): void {
    this.page++;
    this.load(true);
  }

  private load(append = false): void {
    this.workflows.journey(this.documentType(), this.name(), this.page).subscribe({
      next: page => this.journey.set(append && this.journey()
        ? { steps: [...this.journey()!.steps, ...page.steps], more: page.more } : page),
      error: () => this.journey.set({ steps: [], more: false })
    });
  }
}
