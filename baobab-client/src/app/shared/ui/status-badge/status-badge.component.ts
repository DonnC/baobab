import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';

import { StatusTone, statusTone } from '../../../utils/helpers/status-tone.helper';

const TONE_CLASSES: Record<StatusTone, string> = {
  success: 'bg-success/10 text-success',
  warning: 'bg-warning-muted text-warning',
  danger: 'bg-destructive-muted text-destructive',
  info: 'bg-info-muted text-info',
  neutral: 'bg-muted text-muted-foreground',
  violet: 'bg-violet-500/10 text-violet-700 dark:text-violet-300',
  teal: 'bg-teal-500/10 text-teal-700 dark:text-teal-300',
  pink: 'bg-pink-500/10 text-pink-700 dark:text-pink-300',
  sky: 'bg-sky-500/10 text-sky-700 dark:text-sky-300'
};

/** A status as a coloured pill. The colour follows the value unless a tone is given. */
@Component({
  selector: 'app-status-badge',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <span [class]="classes()">
      <span class="h-1.5 w-1.5 flex-shrink-0 rounded-full bg-current opacity-80"></span>
      {{ label() }}
    </span>
  `
})
export class StatusBadgeComponent {
  readonly label = input.required<string>();
  readonly tone = input<StatusTone | null>(null);
  readonly size = input<'sm' | 'md'>('sm');

  protected readonly classes = computed(() => {
    const tone = this.tone() ?? statusTone(this.label());
    const size = this.size() === 'md' ? 'px-2.5 py-1 text-xs' : 'px-2 py-0.5 text-[11px]';
    return `inline-flex items-center gap-1.5 whitespace-nowrap rounded-full font-medium ${size} ${TONE_CLASSES[tone]}`;
  });
}
