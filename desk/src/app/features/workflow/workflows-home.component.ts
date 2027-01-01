import { ChangeDetectionStrategy, Component } from '@angular/core';
import { BbIcon } from '@baobab/ui-angular';

import { AppHomeComponent } from '../module-home/app-home.component';

/** Settings › Workflows: a home like an app's, for workflows, approvals and delegations. Arranged like any home. */
@Component({
  selector: 'app-workflows-home',
  imports: [AppHomeComponent, BbIcon],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
<section class="flex-1 overflow-y-auto">
  <div class="mx-auto max-w-5xl px-4 py-6 sm:px-8 sm:py-8">
    <div class="mb-6 flex flex-wrap items-center justify-between gap-x-4 gap-y-3">
      <h1 class="text-2xl font-semibold tracking-tight text-foreground">Workflows</h1>
      @if (home.ready() && !home.editing()) {
      <button type="button" class="bb-btn" title="Arrange this page" (click)="home.customize()">
        <bb-icon name="pencil" [size]="14"></bb-icon>
        Customize
      </button>
      }
    </div>
    <app-home-page #home class="block" appId="workflows" />
  </div>
</section>`
})
export class WorkflowsHomeComponent {}
