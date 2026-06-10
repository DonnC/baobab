import { ChangeDetectionStrategy, Component, input } from '@angular/core';

@Component({
  selector: 'app-status-badge',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <span
      class="inline-flex items-center rounded-full px-2 py-1 text-xs font-medium ring-1 ring-inset"
      [class.bg-emerald-50]="tone() === 'success'"
      [class.text-emerald-700]="tone() === 'success'"
      [class.ring-emerald-600/20]="tone() === 'success'"
      [class.bg-slate-50]="tone() === 'neutral'"
      [class.text-slate-600]="tone() === 'neutral'"
      [class.ring-slate-500/10]="tone() === 'neutral'"
      [class.bg-amber-50]="tone() === 'warning'"
      [class.text-amber-700]="tone() === 'warning'"
      [class.ring-amber-600/20]="tone() === 'warning'">
      {{ label() }}
    </span>
  `
})
export class StatusBadgeComponent {
  readonly label = input.required<string>();
  readonly tone = input<'success' | 'neutral' | 'warning'>('neutral');
}
