import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';

import { StatusTone, statusTone } from './status-tone.js';

/** A status as a coloured pill. The colour follows the value unless a tone is given. */
@Component({
  selector: 'bb-status-badge',
  changeDetection: ChangeDetectionStrategy.OnPush,
  styles: `
    span { display: inline-flex; align-items: center; gap: 6px; padding: 2px 8px; border-radius: 999px; font-size: 11px; font-weight: 500; line-height: 1.5; white-space: nowrap; }
    span::before { content: ''; width: 6px; height: 6px; flex-shrink: 0; border-radius: 999px; background: currentColor; opacity: .8; }
    .md { padding: 4px 10px; font-size: 12px; line-height: 16px; }
    .success { background: rgb(var(--bb-success) / .1); color: rgb(var(--bb-success)); }
    .warning { background: rgb(var(--bb-warning-muted)); color: rgb(var(--bb-warning)); }
    .danger { background: rgb(var(--bb-destructive-muted)); color: rgb(var(--bb-destructive)); }
    .info { background: rgb(var(--bb-info-muted)); color: rgb(var(--bb-info)); }
    .neutral { background: rgb(var(--bb-muted)); color: rgb(var(--bb-muted-foreground)); }
    .violet { background: rgb(var(--bb-violet) / .1); color: rgb(var(--bb-violet)); }
    .teal { background: rgb(var(--bb-teal) / .1); color: rgb(var(--bb-teal)); }
    .pink { background: rgb(var(--bb-pink) / .1); color: rgb(var(--bb-pink)); }
    .sky { background: rgb(var(--bb-sky) / .1); color: rgb(var(--bb-sky)); }
  `,
  template: `<span [class]="[shownTone(), size()]">{{ label() }}</span>`
})
export class BbStatusBadge {
  readonly label = input.required<string>();
  readonly tone = input<StatusTone | null>(null);
  readonly size = input<'sm' | 'md'>('sm');

  protected readonly shownTone = computed(() => this.tone() ?? statusTone(this.label()));
}
