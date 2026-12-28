import { ChangeDetectionStrategy, Component, inject, output, resource, signal } from '@angular/core';
import { FormField, FormRoot, form, maxLength, required } from '@angular/forms/signals';
import { BbDialog, BbOverlay } from '@baobab/ui-angular';

import { problem } from '../core/session';
import { PRIORITIES, Tasks } from '../core/tasks';

@Component({
  selector: 'app-new-task',
  imports: [BbDialog, FormField, FormRoot],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <form [formRoot]="form">
      <bb-dialog title="New task" (closed)="closed.emit(undefined)">
        @if (failure(); as text) {
          <p class="mb-4 rounded-md bg-destructive-muted p-3 text-sm text-destructive" role="alert">{{ text }}</p>
        }
        <label class="bb-label" for="new-subject">Subject</label>
        <input class="bb-input" id="new-subject" [formField]="form.subject" />
        <label class="bb-label mt-4" for="new-project">Project</label>
        <select class="bb-select" id="new-project" [formField]="form.project">
          <option value="">No project</option>
          @for (project of projects.hasValue() ? projects.value() : []; track project.id) {
            <option [value]="project.id">{{ project.project_name || project.name }}</option>
          }
        </select>
        <div class="mt-4 grid grid-cols-2 gap-4">
          <div>
            <label class="bb-label" for="new-priority">Priority</label>
            <select class="bb-select" id="new-priority" [formField]="form.priority">
              @for (priority of priorities; track priority) { <option [value]="priority">{{ priority }}</option> }
            </select>
          </div>
          <div>
            <label class="bb-label" for="new-due">Due date</label>
            <input class="bb-input" id="new-due" type="date" [formField]="form.due_date" />
          </div>
        </div>
        <label class="bb-label mt-4" for="new-description">Description</label>
        <textarea class="bb-textarea" id="new-description" rows="4" [formField]="form.description"></textarea>
        <button bbDialogActions class="bb-btn bb-btn-primary" type="submit" [disabled]="form().submitting() || form().invalid()">
          {{ form().submitting() ? 'Creating…' : 'Create' }}
        </button>
      </bb-dialog>
    </form>
  `,
})
export class NewTask {
  /** The new task's name, or nothing when the person changed their mind. */
  readonly closed = output<string | undefined>();

  private readonly tasks = inject(Tasks);
  private readonly overlay = inject(BbOverlay);
  protected readonly priorities = PRIORITIES;
  protected readonly failure = signal('');
  protected readonly projects = resource({ loader: ({ abortSignal }) => this.tasks.projectChoices(abortSignal) });
  private readonly values = signal({ subject: '', project: '', priority: 'Medium', due_date: '', description: '' });
  protected readonly form = form(this.values, path => {
    required(path.subject);
    maxLength(path.subject, 140);
  }, { name: 'new-task', submission: { action: () => this.create() } });

  private async create(): Promise<undefined> {
    const values = this.values();
    this.failure.set('');
    try {
      const task = await this.tasks.create({ ...values, subject: values.subject.trim(), status: 'Open',
        project: values.project || null, due_date: values.due_date || null });
      this.overlay.showSuccess('Task created', task.subject);
      this.closed.emit(task.name);
    } catch (error) {
      this.failure.set(problem(error));
    }
    return undefined;
  }
}
