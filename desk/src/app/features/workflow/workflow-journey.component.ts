import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { DatePipe } from '@angular/common';
import { BbIcon } from '@baobab/ui-angular';

import { WorkflowJourney, WorkflowService, WorkflowStatus, WorkflowStep } from './workflow.service';

interface Round { round: number; steps: WorkflowStep[]; }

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
              <h3 class="mb-2 mt-1 text-xs font-semibold uppercase tracking-wide text-muted-foreground">Round {{ round.round }}</h3>
              <ol class="mb-3 space-y-2 border-l border-border pl-4">
                @for (step of round.steps; track step.step) {
                  <li>
                    <div class="flex flex-wrap items-baseline gap-x-2 text-sm">
                      <span class="font-medium text-foreground">{{ step.state }}</span>
                      @if (step.revision > 1) { <span class="text-xs text-muted-foreground">revision {{ step.revision }}</span> }
                      <span class="text-xs text-muted-foreground">{{ step.entered | date: 'medium' }}</span>
                      @if (!step.closed) { <span class="rounded bg-primary/10 px-1.5 text-[11px] font-medium text-primary">now</span> }
                    </div>
                    @for (decision of step.decisions; track decision.at + decision.by) {
                      <p class="mt-0.5 text-xs text-foreground">
                        <span class="font-medium">{{ decision.by }}</span> · {{ decision.action }}
                        <span class="text-muted-foreground">· {{ decision.at | date: 'medium' }}</span>
                        @if (decision.reason) { <span class="block text-muted-foreground">"{{ decision.reason }}"</span> }
                      </p>
                    }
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

  protected readonly rounds = computed<Round[]>(() => {
    const rounds: Round[] = [];
    for (const step of this.journey()?.steps ?? []) {
      const last = rounds[rounds.length - 1];
      if (last?.round === step.round) last.steps.push(step); else rounds.push({ round: step.round, steps: [step] });
    }
    return rounds;
  });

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
