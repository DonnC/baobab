import { ChangeDetectionStrategy, Component, computed, effect, inject, signal, untracked } from '@angular/core';
import { DatePipe, NgTemplateOutlet } from '@angular/common';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { toSignal } from '@angular/core/rxjs-interop';
import { map } from 'rxjs';
import { firstValueFrom } from 'rxjs';
import { BbEmptyState, BbOverlay } from '@baobab/ui-angular';

import { APP_ROUTE, DESK_ROUTE } from '../../utils/constants/routes.const';
import { BaobabHttpService } from '../../data-access/api/baobab-http.service';
import { WorkflowDone, WorkflowService, WorkflowTask } from './workflow.service';

const PAGE_SIZE = 50;
const RECENT = 5;
const MAX_BULK = 100;

/**
 * Records waiting for the signed-in user's decision, oldest first, with approve-many for one document type; below them
 * their latest decisions, and with `?view=decided` every decision they made, newest first.
 */
@Component({
  selector: 'app-my-approvals',
  imports: [DatePipe, NgTemplateOutlet, RouterLink, BbEmptyState],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <section class="flex-1 overflow-y-auto">
      <div class="mx-auto max-w-4xl px-8 py-8">
        @if (view() === 'decided') {
          <div class="mb-6 flex items-center gap-3">
            <h1 class="flex-1 text-xl font-semibold tracking-tight text-foreground">Your decisions</h1>
            <a [routerLink]="[]" class="text-xs text-primary hover:underline">Back to My approvals</a>
          </div>
          @if (historyFailed()) {
            <p class="mb-3 text-xs text-destructive">Your decisions could not be loaded. <button type="button" class="underline" (click)="loadHistory()">Try again</button></p>
          } @else {
            <ng-container *ngTemplateOutlet="decidedList; context: { $implicit: history() }" />
          }
          @if (historyMore()) {
            <button type="button" (click)="loadHistory()" [disabled]="busy()" class="bb-btn mt-4">Show more</button>
          }
        } @else {
        <div class="mb-6 flex items-center gap-3">
          <h1 class="flex-1 text-xl font-semibold tracking-tight text-foreground">My approvals</h1>
          <a [routerLink]="['/', deskRoute, 'documents', 'WorkflowDelegation']" class="text-xs text-primary hover:underline"
            title="Let someone decide your approvals while you are away">Delegate my approvals</a>
          <a [routerLink]="['requests']" class="text-xs text-primary hover:underline"
            title="For people who manage workflows: requests that are held, late, back with their maker or that nobody can decide">Requests in progress</a>
          @if (selected().size) {
            <button type="button" class="bb-btn bb-btn-primary" [disabled]="busy() || !bulkAction()" (click)="approveSelected()"
              [title]="bulkAction() ? 'Press ' + bulkAction() + ' on every selected request' : 'Select requests of one document type with the same approve button'">
              {{ bulkAction() ?? 'Approve' }} {{ selected().size }}</button>
          }
        </div>
        <div class="mb-4 flex flex-wrap items-center gap-2" role="search" aria-label="Filter my approvals">
          <input class="bb-input w-56" type="search" placeholder="Search title or number" [value]="search()"
            (input)="searchFor($any($event.target).value)" aria-label="Search title or number" />
          <select class="bb-select w-48" (change)="chooseDocument($any($event.target).value)" aria-label="Document">
            <option value="" [selected]="!document()">All documents</option>
            @for (type of documentTypes(); track type.value) { <option [value]="type.value" [selected]="type.value === document()">{{ type.label }}</option> }
          </select>
          @if (document() && stepChoices().length) {
            <select class="bb-select w-48" (change)="chooseStep($any($event.target).value)" aria-label="Step">
              <option value="" [selected]="!step()">All steps</option>
              @for (name of stepChoices(); track name) { <option [value]="name" [selected]="name === step()">{{ name }}</option> }
            </select>
          }
          <label class="flex items-center gap-2 text-xs text-muted-foreground">
            <input type="checkbox" [checked]="overdueOnly()" (change)="toggleOverdue()"> Overdue only
          </label>
        </div>
        @if (failed() && !tasks()?.length) {
          <div class="rounded-lg border border-border bg-card px-4 py-6 text-center">
            <p class="text-sm font-medium text-foreground">Your approvals could not be loaded</p>
            <p class="mt-1 text-xs text-muted-foreground">This does not mean nothing is waiting. Try again in a moment.</p>
            <button type="button" class="bb-btn mt-3" [disabled]="busy()" (click)="retry()">Try again</button>
          </div>
        } @else if (tasks(); as list) {
          @if (failed()) {
            <p class="mb-3 text-xs text-destructive">The list may be out of date: it could not be refreshed. <button type="button" class="underline" (click)="retry()">Try again</button></p>
          }
          @if (list.length) {
            <ul class="divide-y divide-border overflow-hidden rounded-lg border border-border bg-card">
              @for (task of list; track task.document_type + task.name) {
                <li class="flex items-center gap-3 px-4 py-2.5">
                  <input type="checkbox" [checked]="selected().has(key(task))" (change)="toggle(task)"
                    [attr.aria-label]="'Select ' + task.title">
                  <a [routerLink]="['/', deskRoute, appRoute, task.document_type, task.name]" class="min-w-0 flex-1 hover:underline">
                    <span class="block truncate text-sm font-medium text-foreground">{{ task.title }}</span>
                    <span class="block truncate text-xs text-muted-foreground">{{ task.document_type }} · {{ task.state }}
                      @if (task.round > 1) { · round {{ task.round }} }</span>
                    @if (summaryOf(task); as line) { <span class="block truncate text-xs text-foreground/80">{{ line }}</span> }
                  </a>
                  @if (task.due) {
                    <span class="text-xs" [class.text-destructive]="task.overdue" [class.text-muted-foreground]="!task.overdue">
                      {{ task.overdue ? 'Overdue since' : 'Due' }} {{ task.due | date: 'd MMM y, HH:mm' }}</span>
                  } @else {
                    <span class="text-xs text-muted-foreground">Since {{ task.entered | date: 'd MMM y' }}</span>
                  }
                </li>
              }
            </ul>
            @if (more()) {
              <button type="button" (click)="load()" [disabled]="busy()" class="bb-btn mt-4">Show more</button>
            }
          } @else {
            @if (filtered()) {
              <bb-empty-state title="Nothing matches" message="No request waiting for you matches these filters."></bb-empty-state>
            } @else {
              <bb-empty-state title="Nothing waiting for you" message="Requests that need your decision appear here."></bb-empty-state>
            }
          }
        }
        @if (recent()?.length) {
          <div class="mb-3 mt-8 flex items-center gap-3">
            <h2 class="flex-1 text-sm font-semibold text-foreground">Your recent decisions</h2>
            <a [routerLink]="[]" [queryParams]="{ view: 'decided' }" class="text-xs text-primary hover:underline">See all your decisions</a>
          </div>
          <ng-container *ngTemplateOutlet="decidedList; context: { $implicit: recent() }" />
        }
        }
        <ng-template #decidedList let-rows>
          @if (rows?.length) {
            <ul class="divide-y divide-border overflow-hidden rounded-lg border border-border bg-card">
              @for (row of rows; track row.at + row.name) {
                <li>
                  <a [routerLink]="['/', deskRoute, appRoute, row.document_type, row.name]" class="flex items-center gap-3 px-4 py-2.5 hover:bg-accent">
                    <span class="min-w-0 flex-1">
                      <span class="block truncate text-sm font-medium text-foreground">{{ row.title }}</span>
                      <span class="block truncate text-xs text-muted-foreground">{{ row.document_type }} · {{ row.action }} at {{ row.state }}
                        @if (row.reason) { · "{{ row.reason }}" }</span>
                    </span>
                    <span class="text-xs text-muted-foreground">{{ row.at | date: 'd MMM y, HH:mm' }}</span>
                  </a>
                </li>
              }
            </ul>
          } @else if (rows) {
            <bb-empty-state title="No decisions yet" message="Approvals, returns and rejections you make appear here."></bb-empty-state>
          }
        </ng-template>
      </div>
    </section>
  `
})
export class MyApprovalsComponent {
  private readonly workflows = inject(WorkflowService);
  private readonly overlay = inject(BbOverlay);
  private readonly api = inject(BaobabHttpService);
  protected readonly search = signal('');
  protected readonly document = signal<string | null>(null);
  protected readonly step = signal<string | null>(null);
  protected readonly stepChoices = signal<string[]>([]);
  /** Document types a workflow governs, for the Document filter; the short list, not definitions. */
  protected readonly documentTypes = signal<{ value: string; label: string }[]>([]);
  protected readonly filtered = computed(() => !!(this.search().trim() || this.document() || this.overdueOnly()));
  private searchTimer: ReturnType<typeof setTimeout> | undefined;
  protected readonly deskRoute = DESK_ROUTE;
  protected readonly appRoute = APP_ROUTE;
  protected readonly tasks = signal<WorkflowTask[] | null>(null);
  protected readonly selected = signal(new Set<string>());
  protected readonly overdueOnly = signal(false);
  protected readonly more = signal(false);
  protected readonly busy = signal(false);
  protected readonly failed = signal(false);
  /** The approve button every selected request shares, or null when they differ in type or button. */
  protected readonly bulkAction = computed(() => {
    const chosen = (this.tasks() ?? []).filter(task => this.selected().has(this.key(task)));
    if (!chosen.length || new Set(chosen.map(task => task.document_type)).size !== 1) return null;
    const buttons = new Set(chosen.map(task => task.approve));
    const only = [...buttons][0];
    return buttons.size === 1 && only ? only : null;
  });
  protected readonly view = toSignal(inject(ActivatedRoute).queryParamMap.pipe(map(params => params.get('view'))), { initialValue: null });
  protected readonly recent = signal<WorkflowDone[] | null>(null);
  protected readonly history = signal<WorkflowDone[] | null>(null);
  protected readonly historyMore = signal(false);
  protected readonly historyFailed = signal(false);
  private offset = 0;
  private historyOffset = 0;

  constructor() {
    this.load();
    this.workflows.refreshCount();
    this.api.getDocumentSummaries().subscribe({
      next: types => this.documentTypes.set(types.filter(type => type.workflow)
        .map(type => ({ value: type.resource_name, label: type.resource_label || type.resource_name }))
        .sort((a, b) => a.label.localeCompare(b.label))),
      error: () => this.documentTypes.set([])
    });
    this.workflows.decided(RECENT, 0).subscribe({ next: rows => this.recent.set(rows), error: () => this.recent.set([]) });
    effect(() => { if (this.view() === 'decided' && !this.history()) untracked(() => this.loadHistory()); });
  }

  protected loadHistory(): void {
    this.busy.set(true);
    this.workflows.decided(PAGE_SIZE, this.historyOffset).subscribe({
      next: rows => {
        this.historyOffset += PAGE_SIZE;
        this.history.update(list => [...(list ?? []), ...rows]);
        this.historyMore.set(rows.length === PAGE_SIZE);
        this.historyFailed.set(false);
        this.busy.set(false);
      },
      error: () => { this.historyFailed.set(true); this.busy.set(false); }
    });
  }

  protected key(task: WorkflowTask): string { return `${task.document_type}\u0000${task.name}`; }

  protected toggle(task: WorkflowTask): void {
    const next = new Set(this.selected());
    const key = this.key(task);
    if (next.has(key)) next.delete(key);
    else if (next.size >= MAX_BULK) {
      this.overlay.showInfo('Approve many', `Choose at most ${MAX_BULK} requests at a time.`);
      return;
    } else next.add(key);
    this.selected.set(next);
  }

  /** The request's summary columns as one short line: "Amount 1,200,000 · Branch Harare". */
  protected summaryOf(task: WorkflowTask): string {
    return Object.entries(task.summary ?? {})
      .map(([label, value]) => `${label} ${typeof value === 'number' ? value.toLocaleString() : value === true ? 'Yes' : value === false ? 'No' : value}`)
      .join(' · ');
  }

  protected searchFor(text: string): void {
    clearTimeout(this.searchTimer);
    this.searchTimer = setTimeout(() => { this.search.set(text); this.reset(); }, 300);
  }

  protected chooseDocument(type: string): void {
    this.document.set(type || null);
    this.step.set(null);
    this.stepChoices.set([]);
    if (type) this.workflows.steps(type).subscribe({ next: steps => this.stepChoices.set(steps), error: () => this.stepChoices.set([]) });
    this.reset();
  }

  protected chooseStep(name: string): void {
    this.step.set(name || null);
    this.reset();
  }

  protected toggleOverdue(): void {
    this.overdueOnly.update(value => !value);
    this.reset();
  }

  protected load(): void {
    this.busy.set(true);
    this.workflows.pending(PAGE_SIZE, this.offset,
      { overdue: this.overdueOnly(), document: this.document(), state: this.step(), q: this.search().trim() || null }).subscribe({
      next: page => {
        this.offset += PAGE_SIZE;
        this.tasks.update(list => [...(list ?? []), ...page]);
        this.more.set(page.length === PAGE_SIZE);
        this.failed.set(false);
        this.busy.set(false);
      },
      // Keeps what was shown and says it may be stale; never turns a failure into "nothing waiting".
      error: () => { this.failed.set(true); this.busy.set(false); }
    });
  }

  protected retry(): void {
    this.reset();
  }

  protected async approveSelected(): Promise<void> {
    const action = this.bulkAction();
    if (!action) {
      this.overlay.showInfo('Approve many', 'Select requests of one document type with the same approve button.');
      return;
    }
    const chosen = (this.tasks() ?? []).filter(task => this.selected().has(this.key(task)));
    const type = chosen[0].document_type;
    if (!await firstValueFrom(this.overlay.confirm(`${action} ${chosen.length} ${type} request(s)?`, action))) return;
    this.busy.set(true);
    const steps = Object.fromEntries(chosen.map(task => [task.name, task.step]));
    const results = await firstValueFrom(this.workflows.actMany(type, steps, action, null)).catch(() => null);
    this.busy.set(false);
    if (!results) return;
    const skipped = results.filter(result => !result.ok);
    const done = results.length - skipped.length;
    this.overlay.showInfo(action, skipped.length
      ? `${done} done, ${skipped.length} skipped: ${skipped.map(result => `${result.name} (${result.message ?? result.error})`).join('; ')}`
      : `${done} done.`);
    this.reset();
    this.workflows.refreshCount();
  }

  private reset(): void {
    this.offset = 0;
    this.selected.set(new Set());
    this.tasks.set(null);
    this.load();
  }
}
