import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';

import { initials } from './initials.js';

/** A person's initials in a circle. Decorative: show their name beside it. */
@Component({
  selector: 'bb-avatar',
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { 'aria-hidden': 'true', '[style.width.px]': 'size()', '[style.height.px]': 'size()', '[style.font-size.px]': 'size() * .36' },
  styles: `:host { display: inline-flex; flex-shrink: 0; align-items: center; justify-content: center; border-radius: 999px; background: rgb(var(--bb-brand-muted)); color: rgb(var(--bb-brand)); font-weight: 700; line-height: 1; }`,
  template: `{{ letters() }}`
})
export class BbAvatar {
  /** A name or an email. */
  readonly name = input.required<string | null | undefined>();
  readonly size = input(32);
  protected readonly letters = computed(() => initials(this.name()));
}
