import { ChangeDetectionStrategy, Component, input, output } from '@angular/core';

@Component({
  selector: 'app-empty-state',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <section class="rounded-lg border border-dashed border-slate-300 bg-card p-8 text-center">
      <h2 class="text-lg font-semibold text-foreground">{{ title() }}</h2>
      <p class="mt-2 text-sm text-muted-foreground">{{ message() }}</p>
      @if (action(); as label) {
        <button type="button"
          class="mt-4 rounded-md border border-border px-3 py-1.5 text-xs font-medium text-foreground transition-colors hover:bg-accent"
          (click)="acted.emit()">{{ label }}</button>
      }
    </section>
  `
})
export class EmptyStateComponent {
  readonly title = input.required<string>();
  readonly message = input.required<string>();
  /** A button under the message, such as Retry; none when empty. */
  readonly action = input('');
  readonly acted = output<void>();
}
