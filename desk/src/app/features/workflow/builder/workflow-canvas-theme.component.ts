import { ChangeDetectionStrategy, Component, ViewEncapsulation } from '@angular/core';

/** Carries the canvas styles for the workflow builder; renders nothing and loads only with the builder. */
@Component({
  selector: 'app-workflow-canvas-theme',
  template: '',
  styleUrl: './workflow-canvas-theme.component.scss',
  encapsulation: ViewEncapsulation.None,
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class WorkflowCanvasTheme {}
