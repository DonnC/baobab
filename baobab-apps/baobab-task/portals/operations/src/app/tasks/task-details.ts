import { ChangeDetectionStrategy, Component, inject, input, linkedSignal, output, resource, signal } from '@angular/core';
import { FormField, FormRoot, disabled, form, readonly } from '@angular/forms/signals';
import { BbDatetime, BbDialog, BbEmptyState, BbIcon, BbOverlay } from '@baobab/ui-angular';

import { Due } from '../core/due';
import { Session, problem } from '../core/session';
import { PRIORITIES, STATUSES, Tasks } from '../core/tasks';

@Component({
  selector: 'app-task-details',
  imports: [BbDatetime, BbDialog, BbEmptyState, BbIcon, Due, FormField, FormRoot],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './task-details.html',
})
export class TaskDetails {
  readonly name = input.required<string>();
  readonly closed = output<void>();

  private readonly tasks = inject(Tasks);
  private readonly overlay = inject(BbOverlay);
  protected readonly canWrite = inject(Session).canWrite;
  protected readonly statuses = STATUSES;
  protected readonly priorities = PRIORITIES;
  protected readonly problem = problem;
  protected readonly failure = signal('');

  protected readonly task = resource({ params: () => this.name(), loader: ({ params, abortSignal }) => this.tasks.get(params, abortSignal) });
  private readonly values = linkedSignal(() => {
    const task = this.task.hasValue() ? this.task.value() : null;
    return { status: task?.status ?? '', priority: task?.priority ?? '', description: task?.description ?? '' };
  });
  protected readonly form = form(this.values, path => {
    disabled(path.status, () => !this.canWrite());
    disabled(path.priority, () => !this.canWrite());
    readonly(path.description, () => !this.canWrite());
  }, { name: 'task', submission: { action: () => this.save() } });

  private async save(): Promise<undefined> {
    const task = this.task.value();
    if (!task || !this.canWrite()) return undefined;
    this.failure.set('');
    try {
      this.task.set(await this.tasks.save(task, this.values()));
      this.overlay.showSuccess('Task saved', task.subject);
    } catch (error) {
      this.failure.set(problem(error));
    }
    return undefined;
  }
}
