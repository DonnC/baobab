import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { ActivatedRoute } from '@angular/router';
import { BbIcon } from '@baobab/ui-angular';

import { AppHomeComponent } from './app-home.component';

/**
 * A home Baobab ships for a group of its own screens, such as Notifications or Jobs: shortcuts, counts and short lists,
 * arranged like any app's home. The route names the home and its title.
 */
@Component({
  selector: 'app-framework-home',
  imports: [AppHomeComponent, BbIcon],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
<section class="flex-1 overflow-y-auto">
  <div class="mx-auto max-w-5xl px-4 py-6 sm:px-8 sm:py-8">
    <div class="mb-6 flex flex-wrap items-center justify-between gap-x-4 gap-y-3">
      <h1 class="text-2xl font-semibold tracking-tight text-foreground">{{ title }}</h1>
      @if (home.ready() && !home.editing()) {
      <button type="button" class="bb-btn" title="Arrange this page" (click)="home.customize()">
        <bb-icon name="pencil" [size]="14"></bb-icon>
        Customize
      </button>
      }
    </div>
    <app-home-page #home class="block" [appId]="appId" />
  </div>
</section>`
})
export class FrameworkHomeComponent {
  private readonly data = inject(ActivatedRoute).snapshot.data;
  protected readonly appId = String(this.data['homeId']);
  protected readonly title = String(this.data['title']);
}
