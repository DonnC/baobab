import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { DatePipe } from '@angular/common';
import { BbIcon } from '@baobab/ui-angular';

import { WorkflowJourney, WorkflowService, WorkflowStatus, WorkflowStep } from './workflow.service';

interface Round { round: number; steps: WorkflowStep[]; why: string | null; }
interface Tone { label: string; dot: string; text: string; }

const TONES: Record<string, Tone> = {
  now: { label: 'In progress', dot: 'border-brand bg-brand/20 animate-pulse', text: 'text-brand' },
  approve: { label: 'Approved', dot: 'border-success bg-success', text: 'text-success' },
  reject: { label: 'Rejected', dot: 'border-destructive bg-destructive', text: 'text-destructive' },
  return: { label: 'Returned', dot: 'border-warning bg-warning', text: 'text-warning' },
  move: { label: 'Done', dot: 'border-muted-foreground bg-muted-foreground', text: 'text-muted-foreground' }
};

/**
 * The approval journey above a form in a workflow: closed by default, with a one-line summary, and loaded only when a
 * person opens it. Reloads after the record moves.
 */
@Component({
  selector: 'app-workflow-journey',
  imports: [DatePipe, BbIcon],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <section class="mx-6 mb-4 overflow-hidden rounded-lg border border-border bg-card">
      <button type="button" (click)="toggle()" [attr.aria-expanded]="open()"
        class="flex w-full items-center gap-2 px-4 py-2.5 text-left transition-colors hover:bg-accent">
        <bb-icon [name]="open() ? 'chevron-down' : 'chevron-right'" [size]="14" class="text-muted-foreground"></bb-icon>
        <span class="text-sm font-medium text-foreground">Approval journey</span>
        <span class="min-w-0 flex-1 truncate text-xs text-muted-foreground">{{ summary() }}</span>
        <span class="text-xs text-muted-foreground">{{ open() ? 'Hide' : 'Show who decided what, and when' }}</span>
      </button>
      @if (open()) {
        <div class="border-t border-border px-4 py-3">
          @if (journey(); as data) {
            @for (round of rounds(); track round.round) {
              @if (rounds().length > 1) {
                <h3 class="mb-2 text-[11px] font-semibold uppercase tracking-wide text-muted-foreground">
                  Round {{ round.round }}@if (round.why) { <span class="ml-1 font-normal normal-case tracking-normal">· {{ round.why }}</span> }
                </h3>
              }
              <ol class="mb-3">
                @for (step of round.steps; track step.step; let last = $last) {
                  <li class="relative flex gap-3 pb-3">
                    @if (!last) { <span class="absolute left-[7px] top-5 h-full w-px bg-border" aria-hidden="true"></span> }
                    <span class="relative mt-1 flex h-[15px] w-[15px] shrink-0 items-center justify-center rounded-full border-2"
                      [class]="tone(step).dot" [title]="tone(step).label"></span>
                    <div class="min-w-0 flex-1">
                      <div class="flex flex-wrap items-baseline gap-x-2">
                        <span class="text-sm font-medium text-foreground">{{ step.state }}</span>
                        <span class="text-xs" [class]="tone(step).text">{{ tone(step).label }}</span>
                        @if (step.revision > 1) { <span class="text-xs text-muted-foreground">· revision {{ step.revision }}</span> }
                        <span class="ml-auto text-xs text-muted-foreground" [title]="(step.entered | date: 'medium') ?? ''">{{ duration(step) }}</span>
                      </div>
                      @if (!step.closed && current(); as now) {
                        @for (need of now.needed; track need.who) {
                          <div class="mt-1 flex items-center gap-2 text-xs text-muted-foreground">
                            <span class="h-1.5 w-20 overflow-hidden rounded-full bg-muted">
                              <span class="block h-full rounded-full bg-brand" [style.width.%]="need.need ? (100 * need.done / need.need) : 0"></span>
                            </span>
                            {{ need.done }} of {{ need.need }} · {{ need.who }}
                          </div>
                        }
                      }
                      @for (decision of step.decisions; track decision.at + decision.by) {
                        <p class="mt-1 text-xs text-foreground">
                          <span class="font-medium">{{ decision.action }}</span> by {{ decision.by }}
                          <span class="text-muted-foreground" [title]="(decision.at | date: 'medium') ?? ''">· {{ decision.at | date: 'd MMM, HH:mm' }}</span>
                          @if (decision.reason) { <span class="mt-0.5 block border-l-2 border-border pl-2 text-muted-foreground">{{ decision.reason }}</span> }
                        </p>
                      }
                    </div>
                  </li>
                }
              </ol>
            }
            @if (data.more) {
              <button type="button" class="bb-btn" (click)="more()">Show older steps</button>
            }
          } @else {
            <p class="text-xs text-muted-foreground">Loading…</p>
          }
        </div>
      }
    </section>
  `
})
export class WorkflowJourneyComponent {
  private readonly workflows = inject(WorkflowService);
  readonly documentType = input.required<string>();
  readonly name = input.required<string>();
  readonly status = input<WorkflowStatus | null>(null);
  protected readonly open = signal(false);
  protected readonly journey = signal<WorkflowJourney | null>(null);
  private page = 0;

  protected readonly summary = computed(() => {
    const status = this.status();
    if (!status) return '';
    const parts = [status.state];
    if (status.round > 1) parts.push(`round ${status.round}`);
    if (status.revision > 1) parts.push(`revision ${status.revision}`);
    return parts.join(' · ');
  });

  protected readonly current = computed(() => this.status());

  /** Steps by round; a later round says what started it, such as a return with its reason. */
  protected readonly rounds = computed<Round[]>(() => {
    const rounds: Round[] = [];
    let previous: WorkflowStep | null = null;
    for (const step of this.journey()?.steps ?? []) {
      const last = rounds[rounds.length - 1];
      if (last?.round === step.round) last.steps.push(step);
      else {
        const ended = previous?.decisions[previous.decisions.length - 1];
        rounds.push({ round: step.round, steps: [step], why: ended ? `${ended.action} by ${ended.by}` : null });
      }
      previous = step;
    }
    return rounds;
  });

  protected tone(step: WorkflowStep): Tone {
    if (!step.closed) return TONES['now'];
    const last = step.decisions[step.decisions.length - 1]?.decision;
    return TONES[last ?? 'move'] ?? TONES['move'];
  }

  /** How long a step took, or has been waiting. */
  protected duration(step: WorkflowStep): string {
    const start = Date.parse(step.entered);
    const end = step.closed ? Date.parse(step.closed) : Date.now();
    if (Number.isNaN(start) || Number.isNaN(end)) return '';
    const minutes = Math.max(0, Math.round((end - start) / 60000));
    const span = minutes < 60 ? `${minutes} min` : minutes < 2880 ? `${Math.round(minutes / 60)} h` : `${Math.round(minutes / 1440)} d`;
    return step.closed ? `took ${span}` : `waiting ${span}`;
  }

  constructor() {
    // A move changes the status: reload what is open, keep closed sections closed and unfetched.
    effect(() => {
      this.status();
      untracked(() => { this.journey.set(null); this.page = 0; if (this.open()) this.load(); });
    });
  }

  protected toggle(): void {
    this.open.update(value => !value);
    if (this.open() && !this.journey()) this.load();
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
