import { ChangeDetectionStrategy, Component, computed, inject, resource } from '@angular/core';
import { RouterLink } from '@angular/router';
import { BbEmptyState, BbIcon, BbPageHeader, BbStatusBadge } from '@baobab/ui-angular';

import { Due, isLate } from '../core/due';
import { Session, problem } from '../core/session';
import { Tasks } from '../core/tasks';

@Component({
  selector: 'app-overview',
  imports: [BbEmptyState, BbIcon, BbPageHeader, BbStatusBadge, Due, RouterLink],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './overview.html',
})
export class OverviewPage {
  private readonly tasks = inject(Tasks);
  protected readonly canCreate = inject(Session).canCreate;
  protected readonly isLate = isLate;
  protected readonly problem = problem;
  protected readonly data = resource({
    params: () => this.tasks.version(),
    loader: async ({ abortSignal }) => {
      const [totals, next, projects] = await Promise.all([this.tasks.overview(abortSignal), this.tasks.list({}, abortSignal),
        this.tasks.projects(abortSignal)]);
      return { totals, next: next.items.filter(task => task.status !== 'Done').slice(0, 6), projects: projects.slice(0, 4) };
    },
  });
  protected readonly cards = computed(() => {
    const totals = this.data.hasValue() ? this.data.value().totals : null;
    return [
      { label: 'Unfinished', value: totals?.active, hint: 'Tasks still to do' },
      { label: 'Past due', value: totals?.overdue, hint: 'Unfinished after their due date' },
      { label: 'Blocked', value: totals?.blocked, hint: 'Waiting on something' },
      { label: 'Done', value: totals?.done, hint: totals ? `Of ${totals.total} tasks` : '' },
    ];
  });
}
