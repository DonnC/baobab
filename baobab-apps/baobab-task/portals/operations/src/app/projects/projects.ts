import { ChangeDetectionStrategy, Component, inject, resource } from '@angular/core';
import { RouterLink } from '@angular/router';
import { BbEmptyState, BbIcon, BbPageHeader, BbStatusBadge } from '@baobab/ui-angular';

import { Due } from '../core/due';
import { Session, problem } from '../core/session';
import { Tasks } from '../core/tasks';

@Component({
  selector: 'app-projects',
  imports: [BbEmptyState, BbIcon, BbPageHeader, BbStatusBadge, Due, RouterLink],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bb-page-header title="Projects" description="The most recent ones.">
      <a class="bb-btn" [href]="desk" target="_blank" rel="noopener">See all in Desk <bb-icon name="external-link" [size]="14" /></a>
    </bb-page-header>
    @if (projects.error(); as error) {
      <bb-empty-state class="mt-6 block" title="Projects could not be loaded" [message]="problem(error)" action="Try again" (acted)="projects.reload()" />
    } @else if (projects.hasValue()) {
      <div class="mt-6 grid gap-4 sm:grid-cols-2 lg:grid-cols-3">
        @for (project of projects.value(); track project.id) {
          <a class="bb-card flex flex-col p-5 hover:border-brand" routerLink="/tasks" [queryParams]="{ project: project.id }">
            <span class="flex items-start justify-between gap-3">
              <strong class="text-sm font-semibold">{{ project.project_name || project.name }}</strong>
              <bb-status-badge [label]="project.status" />
            </span>
            <span class="mt-2 line-clamp-3 flex-1 text-sm text-muted-foreground">{{ project.description }}</span>
            <small class="mt-4 text-xs text-muted-foreground">
              {{ project.start_date | due: 'No start date' }} – {{ project.end_date | due: 'No end date' }}
            </small>
          </a>
        } @empty {
          <bb-empty-state class="sm:col-span-2 lg:col-span-3" title="No projects yet" message="Add one in Desk." />
        }
      </div>
    }
  `,
})
export class Projects {
  private readonly tasks = inject(Tasks);
  protected readonly desk = inject(Session).deskUrl('/app/Project');
  protected readonly problem = problem;
  protected readonly projects = resource({ loader: ({ abortSignal }) => this.tasks.projects(abortSignal) });
}
