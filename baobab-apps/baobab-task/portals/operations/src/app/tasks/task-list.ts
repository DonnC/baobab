import { ChangeDetectionStrategy, Component, inject, input, linkedSignal, resource } from '@angular/core';
import { FormField, debounce, form, maxLength } from '@angular/forms/signals';
import { RouterLink } from '@angular/router';
import { BbDatetime, BbEmptyState, BbIcon, BbPageHeader, BbStatusBadge } from '@baobab/ui-angular';

import { Due, isLate } from '../core/due';
import { Session, problem } from '../core/session';
import { STATUSES, TaskFilter, Tasks } from '../core/tasks';

@Component({
  selector: 'app-task-list',
  imports: [BbDatetime, BbEmptyState, BbIcon, BbPageHeader, BbStatusBadge, Due, FormField, RouterLink],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './task-list.html',
})
export class TaskList {
  /** A project's id, from the address. */
  readonly project = input<string>();

  private readonly tasks = inject(Tasks);
  private readonly session = inject(Session);
  protected readonly canCreate = this.session.canCreate;
  protected readonly statuses = STATUSES;
  protected readonly isLate = isLate;
  protected readonly problem = problem;

  private readonly filter = linkedSignal<TaskFilter>(() => ({ query: '', status: '', project: this.project() ?? '' }));
  /** The search waits for a pause in typing. Every change to the filter loads the list again. */
  protected readonly form = form(this.filter, path => {
    debounce(path.query, 300);
    maxLength(path.query, 120);
  });
  protected readonly projects = resource({ loader: ({ abortSignal }) => this.tasks.projectChoices(abortSignal) });
  protected readonly page = resource({
    params: () => ({ filter: this.filter(), version: this.tasks.version() }),
    loader: ({ params, abortSignal }) => this.tasks.list(params.filter, abortSignal),
  });

  protected reset(): void {
    this.filter.set({ query: '', status: '', project: '' });
  }

  /** The same filter in Desk, which has the whole list. */
  protected deskList(): string {
    const { query, status, project } = this.filter();
    const filters = [['status', '=', status], ['project', '=', project]].filter(([, , value]) => value);
    const params = new URLSearchParams();
    if (filters.length) params.set('filters', JSON.stringify(filters));
    if (query) params.set('q', query);
    return this.session.deskUrl('/app/Task' + (params.size ? '?' + params : ''));
  }
}
