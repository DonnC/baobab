import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { DatePipe } from '@angular/common';
import { RouterLink } from '@angular/router';
import { BbEmptyState } from '@baobab/ui-angular';

import { BaobabHttpService } from '../../data-access/api/baobab-http.service';
import { APP_ROUTE, DESK_ROUTE } from '../../utils/constants/routes.const';
import { RequestProblem, WorkflowRequest, WorkflowService } from './workflow.service';

const PAGE_SIZE = 50;

/** The lists a manager can switch between, each with the words that say what it holds. */
const VIEWS: { problem: RequestProblem; label: string; empty: string }[] = [
  { problem: 'all', label: 'All open', empty: 'No open requests in the workflows you manage.' },
  { problem: 'held', label: 'On hold', empty: 'Nothing is on hold.' },
  { problem: 'overdue', label: 'Overdue', empty: 'Nothing is past its due time.' },
  { problem: 'with_maker', label: 'Back with the person who started it', empty: 'No request is waiting for changes.' },
  { problem: 'no_approver', label: 'Nobody can decide', empty: 'Every request has people who can still decide it.' }
];

/**
 * Open requests of the document types the signed-in user manages workflows for, so held, late or stranded work can be
 * found without knowing its number. Hold, Release and Reassign stay on each request's own form.
 */
@Component({
  selector: 'app-workflow-requests',
  imports: [DatePipe, RouterLink, BbEmptyState],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <section class="flex-1 overflow-y-auto">
      <div class="mx-auto max-w-5xl px-8 py-8">
        <div class="mb-2 flex items-center gap-3">
          <h1 class="flex-1 text-xl font-semibold tracking-tight text-foreground">Requests in progress</h1>
          <a [routerLink]="['..']" class="text-xs text-primary hover:underline">Back to My approvals</a>
        </div>
        <p class="mb-5 text-sm text-muted-foreground">Open requests of the documents whose workflows you manage. Open a request to hold, release or reassign it.</p>
        <div class="mb-4 flex flex-wrap items-center gap-2">
          <div class="flex flex-wrap gap-1" role="tablist" aria-label="Which requests">
            @for (view of views; track view.problem) {
              <button type="button" role="tab" class="bb-btn" [class.bb-btn-primary]="view.problem === problem()"
                [attr.aria-selected]="view.problem === problem()" (click)="choose(view.problem)">{{ view.label }}</button>
            }
          </div>
          <select class="bb-select ml-auto w-48" (change)="chooseDocument($any($event.target).value)" aria-label="Document">
            <option value="" [selected]="!document()">All documents</option>
            @for (type of documentTypes(); track type.value) { <option [value]="type.value" [selected]="type.value === document()">{{ type.label }}</option> }
          </select>
        </div>
        @if (problem() === 'no_approver') {
          <p class="mb-3 text-xs text-muted-foreground">Requests whose approvers left, lost their role, or are too few once the person who
            started it and earlier approvers are left out. Looks at the 500 oldest open requests. Reassign someone, or change who approves.</p>
        }
        @if (failed()) {
          <div class="rounded-lg border border-border bg-card px-4 py-6 text-center">
            <p class="text-sm font-medium text-foreground">The requests could not be loaded</p>
            <button type="button" class="bb-btn mt-3" [disabled]="busy()" (click)="reset()">Try again</button>
          </div>
        } @else if (rows(); as list) {
          @if (list.length) {
            <ul class="divide-y divide-border overflow-hidden rounded-lg border border-border bg-card">
              @for (row of list; track row.document_type + row.name) {
                <li>
                  <a [routerLink]="['/', deskRoute, appRoute, row.document_type, row.name]" class="flex items-center gap-3 px-4 py-2.5 hover:bg-accent">
                    <span class="min-w-0 flex-1">
                      <span class="block truncate text-sm font-medium text-foreground">{{ row.title }}</span>
                      <span class="block truncate text-xs text-muted-foreground">{{ row.document_type }} · {{ row.state }} · waiting for {{ row.waiting_for || 'nobody' }}
                        @if (row.maker) { · started by {{ row.maker }} }</span>
                    </span>
                    @if (row.no_approver) { <span class="rounded-full bg-destructive/10 px-2 py-0.5 text-xs text-destructive">Nobody can decide</span> }
                    @if (row.held != null) { <span class="rounded-full bg-muted px-2 py-0.5 text-xs text-foreground" [title]="row.held">On hold</span> }
                    @if (row.due) {
                      <span class="text-xs" [class.text-destructive]="row.overdue" [class.text-muted-foreground]="!row.overdue">
                        {{ row.overdue ? 'Overdue since' : 'Due' }} {{ row.due | date: 'd MMM y, HH:mm' }}</span>
                    } @else {
                      <span class="text-xs text-muted-foreground">Since {{ row.entered | date: 'd MMM y' }}</span>
                    }
                  </a>
                </li>
              }
            </ul>
            @if (more()) { <button type="button" (click)="load()" [disabled]="busy()" class="bb-btn mt-4">Show more</button> }
          } @else {
            <bb-empty-state title="Nothing here" [message]="emptyMessage()"></bb-empty-state>
          }
        }
      </div>
    </section>
  `
})
export class WorkflowRequestsComponent {
  private readonly workflows = inject(WorkflowService);
  private readonly api = inject(BaobabHttpService);
  protected readonly deskRoute = DESK_ROUTE;
  protected readonly appRoute = APP_ROUTE;
  protected readonly views = VIEWS;
  protected readonly problem = signal<RequestProblem>('all');
  protected readonly document = signal<string | null>(null);
  protected readonly documentTypes = signal<{ value: string; label: string }[]>([]);
  protected readonly rows = signal<WorkflowRequest[] | null>(null);
  protected readonly more = signal(false);
  protected readonly busy = signal(false);
  protected readonly failed = signal(false);
  private offset = 0;

  constructor() {
    this.api.getDocumentSummaries().subscribe({
      next: types => this.documentTypes.set(types.filter(type => type.workflow)
        .map(type => ({ value: type.resource_name, label: type.resource_label || type.resource_name }))
        .sort((a, b) => a.label.localeCompare(b.label))),
      error: () => this.documentTypes.set([])
    });
    this.load();
  }

  protected emptyMessage(): string {
    const view = VIEWS.find(entry => entry.problem === this.problem());
    return `${view?.empty ?? ''} Only documents whose workflows you manage show here.`;
  }

  protected choose(problem: RequestProblem): void {
    this.problem.set(problem);
    this.reset();
  }

  protected chooseDocument(type: string): void {
    this.document.set(type || null);
    this.reset();
  }

  protected load(): void {
    this.busy.set(true);
    this.workflows.requests(this.problem(), this.document(), PAGE_SIZE, this.offset).subscribe({
      next: page => {
        this.offset += PAGE_SIZE;
        this.rows.update(list => [...(list ?? []), ...page]);
        this.more.set(page.length === PAGE_SIZE);
        this.failed.set(false);
        this.busy.set(false);
      },
      error: () => { this.failed.set(true); this.busy.set(false); }
    });
  }

  protected reset(): void {
    this.offset = 0;
    this.rows.set(null);
    this.load();
  }
}
