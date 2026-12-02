import { ChangeDetectionStrategy, Component, input } from '@angular/core';

@Component({
  selector: 'app-empty-state',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <section class="rounded-lg border border-dashed border-slate-300 bg-card p-8 text-center">
      <h2 class="text-lg font-semibold text-foreground">{{ title() }}</h2>
      <p class="mt-2 text-sm text-muted-foreground">{{ message() }}</p>
    </section>
  `
})
export class EmptyStateComponent {
  readonly title = input.required<string>();
  readonly message = input.required<string>();
}
