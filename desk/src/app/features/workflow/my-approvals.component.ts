import { ChangeDetectionStrategy, Component, computed, effect, inject, signal, untracked } from '@angular/core';
import { DatePipe, NgTemplateOutlet } from '@angular/common';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { toSignal } from '@angular/core/rxjs-interop';
import { map } from 'rxjs';
import { firstValueFrom } from 'rxjs';
import { BbEmptyState, BbOverlay } from '@baobab/ui-angular';

import { APP_ROUTE, DESK_ROUTE } from '../../utils/constants/routes.const';
import { WorkflowDone, WorkflowService, WorkflowTask } from './workflow.service';

const PAGE_SIZE = 50;
const RECENT = 5;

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
          <ng-container *ngTemplateOutlet="decidedList; context: { $implicit: history() }" />
          @if (historyMore()) {
            <button type="button" (click)="loadHistory()" [disabled]="busy()" class="bb-btn mt-4">Show more</button>
          }
        } @else {
        <div class="mb-6 flex items-center gap-3">
          <h1 class="flex-1 text-xl font-semibold tracking-tight text-foreground">My approvals</h1>
          <a [routerLink]="['/', deskRoute, 'documents', 'WorkflowDelegation']" class="text-xs text-primary hover:underline"
            title="Let someone decide your approvals while you are away">Delegate my approvals</a>
          <label class="flex items-center gap-2 text-xs text-muted-foreground">
            <input type="checkbox" [checked]="overdueOnly()" (change)="toggleOverdue()"> Overdue only
          </label>
          @if (selected().size) {
            <button type="button" class="bb-btn bb-btn-primary" [disabled]="busy()" (click)="approveSelected()"
              [title]="sameType() ? 'Approve every selected record' : 'Select records of one document type to approve them together'">
              Approve {{ selected().size }}</button>
          }
        </div>
        @if (tasks(); as list) {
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
                  </a>
                  @if (task.due) {
                    <span class="text-xs" [class.text-destructive]="task.overdue" [class.text-muted-foreground]="!task.overdue">
                      {{ task.overdue ? 'Overdue since' : 'Due' }} {{ task.due | date: 'mediumDate' }}</span>
                  } @else {
                    <span class="text-xs text-muted-foreground">Since {{ task.entered | date: 'mediumDate' }}</span>
                  }
                </li>
              }
            </ul>
            @if (more()) {
              <button type="button" (click)="load()" [disabled]="busy()" class="bb-btn mt-4">Show more</button>
            }
          } @else {
            <bb-empty-state title="Nothing waiting for you" message="Requests that need your decision appear here."></bb-empty-state>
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
                    <span class="text-xs text-muted-foreground">{{ row.at | date: 'medium' }}</span>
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
  protected readonly deskRoute = DESK_ROUTE;
  protected readonly appRoute = APP_ROUTE;
  protected readonly tasks = signal<WorkflowTask[] | null>(null);
  protected readonly selected = signal(new Set<string>());
  protected readonly overdueOnly = signal(false);
  protected readonly more = signal(false);
  protected readonly busy = signal(false);
  protected readonly sameType = computed(() => new Set([...this.selected()].map(key => key.split('\u0000')[0])).size === 1);
  protected readonly view = toSignal(inject(ActivatedRoute).queryParamMap.pipe(map(params => params.get('view'))), { initialValue: null });
  protected readonly recent = signal<WorkflowDone[] | null>(null);
  protected readonly history = signal<WorkflowDone[] | null>(null);
  protected readonly historyMore = signal(false);
  private offset = 0;
  private historyOffset = 0;

  constructor() {
    this.load();
    this.workflows.refreshCount();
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
        this.busy.set(false);
      },
      error: () => { this.history.update(list => list ?? []); this.busy.set(false); }
    });
  }

  protected key(task: WorkflowTask): string { return `${task.document_type}\u0000${task.name}`; }

  protected toggle(task: WorkflowTask): void {
    const next = new Set(this.selected());
    const key = this.key(task);
    if (next.has(key)) next.delete(key); else next.add(key);
    this.selected.set(next);
  }

  protected toggleOverdue(): void {
    this.overdueOnly.update(value => !value);
    this.reset();
  }

  protected load(): void {
    this.busy.set(true);
    this.workflows.pending(PAGE_SIZE, this.offset, this.overdueOnly()).subscribe({
      next: page => {
        this.offset += PAGE_SIZE;
        this.tasks.update(list => [...(list ?? []), ...page]);
        this.more.set(page.length === PAGE_SIZE);
        this.busy.set(false);
      },
      error: () => { this.tasks.update(list => list ?? []); this.busy.set(false); }
    });
  }

  protected async approveSelected(): Promise<void> {
    if (!this.sameType()) {
      this.overlay.showInfo('Approve many', 'Select records of one document type to approve them together.');
      return;
    }
    const keys = [...this.selected()];
    const type = keys[0].split('\u0000')[0];
    const names = keys.map(key => key.split('\u0000')[1]);
    if (!await firstValueFrom(this.overlay.confirm(`Approve ${names.length} ${type} record(s)?`, 'Approve many'))) return;
    this.busy.set(true);
    const results = await firstValueFrom(this.workflows.actMany(type, names, 'Approve', null)).catch(() => null);
    this.busy.set(false);
    if (!results) return;
    const skipped = results.filter(result => !result.ok);
    const done = results.length - skipped.length;
    this.overlay.showInfo('Approve many', skipped.length
      ? `${done} approved, ${skipped.length} skipped: ${skipped.map(result => `${result.name} (${result.message ?? result.error})`).join('; ')}`
      : `${done} approved.`);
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
