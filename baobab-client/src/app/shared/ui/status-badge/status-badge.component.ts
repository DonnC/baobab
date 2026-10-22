import { ChangeDetectionStrategy, Component, input } from '@angular/core';

@Component({
  selector: 'app-status-badge',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <span
      class="inline-flex min-h-8 items-center rounded-md border px-2.5 py-1 text-xs font-semibold"
      [class.bg-emerald-50]="tone() === 'success'"
      [class.text-emerald-700]="tone() === 'success'"
      [class.border-emerald-200]="tone() === 'success'"
      [class.bg-slate-50]="tone() === 'neutral'"
      [class.text-slate-600]="tone() === 'neutral'"
      [class.border-slate-200]="tone() === 'neutral'"
      [class.bg-amber-50]="tone() === 'warning'"
      [class.text-amber-700]="tone() === 'warning'"
      [class.border-amber-200]="tone() === 'warning'"
      [class.bg-rose-50]="tone() === 'danger'"
      [class.text-rose-700]="tone() === 'danger'"
      [class.border-rose-200]="tone() === 'danger'">
      {{ label() }}
    </span>
  `
})
export class StatusBadgeComponent {
  readonly label = input.required<string>();
  readonly tone = input<'success' | 'neutral' | 'warning' | 'danger'>('neutral');
}
