import { ChangeDetectionStrategy, Component, input } from '@angular/core';

@Component({
  selector: 'app-status-badge',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <span
      class="inline-flex min-h-8 items-center rounded-md border px-2.5 py-1 text-xs font-semibold"
      [class.bg-brand-muted]="tone() === 'success'"
      [class.text-brand]="tone() === 'success'"
      [class.border-brand/30]="tone() === 'success'"
      [class.bg-muted]="tone() === 'neutral'"
      [class.text-muted-foreground]="tone() === 'neutral'"
      [class.border-border]="tone() === 'neutral'"
      [class.bg-warning-muted]="tone() === 'warning'"
      [class.text-warning]="tone() === 'warning'"
      [class.border-warning/30]="tone() === 'warning'"
      [class.bg-destructive-muted]="tone() === 'danger'"
      [class.text-destructive]="tone() === 'danger'"
      [class.border-destructive/30]="tone() === 'danger'">
      {{ label() }}
    </span>
  `
})
export class StatusBadgeComponent {
  readonly label = input.required<string>();
  readonly tone = input<'success' | 'neutral' | 'warning' | 'danger'>('neutral');
}
