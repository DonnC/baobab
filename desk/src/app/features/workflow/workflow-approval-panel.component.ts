import { ChangeDetectionStrategy, Component, input, output, signal } from '@angular/core';
import { BbIcon } from '@baobab/ui-angular';

import { ResizablePanelDirective } from '../../shared/ui/resizable/resizable-panel.directive';
import { WorkflowJourneyComponent } from './workflow-journey.component';
import { WorkflowStatus } from './workflow.service';

/** The Approval side panel of a record in a workflow: who it waits for and every decision. Widened by dragging its edge. */
@Component({
  selector: 'app-workflow-approval-panel',
  imports: [BbIcon, ResizablePanelDirective, WorkflowJourneyComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <aside bbResizablePanel="approval" aria-label="Approval"
      class="absolute inset-y-0 right-0 z-30 flex h-full w-[min(22rem,calc(100vw-3rem))] shrink-0 flex-col border-l border-border bg-card shadow-xl lg:relative lg:z-auto lg:w-80 lg:shadow-none">
      <div class="flex h-11 shrink-0 items-center gap-2 border-b border-border px-4">
        <bb-icon name="check-check" [size]="15" class="text-brand"></bb-icon>
        <h2 class="text-sm font-medium text-foreground">Approval</h2>
        <button type="button" (click)="refresh.update(value => value + 1)" title="Refresh" aria-label="Refresh"
          class="ml-auto flex h-7 w-7 items-center justify-center rounded-md text-muted-foreground hover:bg-accent hover:text-foreground">
          <bb-icon name="refresh-cw" [size]="14"></bb-icon>
        </button>
        <button type="button" (click)="closed.emit()" title="Close" aria-label="Close"
          class="flex h-7 w-7 items-center justify-center rounded-md text-muted-foreground hover:bg-accent hover:text-foreground">
          <bb-icon name="x" [size]="14"></bb-icon>
        </button>
      </div>
      <app-workflow-journey class="flex min-h-0 flex-1 flex-col" [documentType]="documentType()" [name]="name()" [status]="status()" [refresh]="refresh()" />
    </aside>
  `
})
export class WorkflowApprovalPanelComponent {
  readonly documentType = input.required<string>();
  readonly name = input.required<string>();
  readonly status = input<WorkflowStatus | null>(null);
  readonly closed = output<void>();
  protected readonly refresh = signal(0);
}
