import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';
import { RouterLink } from '@angular/router';

import { APP_ROUTE, DESK_ROUTE } from '../../utils/constants/routes.const';
import { Mention, PERSON, readMentions } from '../../utils/helpers/mention.helper';

/** A text with the people in it highlighted and the records in it linked. Labels are the author's and are never looked up. */
@Component({
  selector: 'app-mention-text',
  imports: [RouterLink],
  changeDetection: ChangeDetectionStrategy.OnPush,
  // On one line: the text keeps its own line breaks, so any here would show.
  template: `@for (part of parts(); track $index) {@if (part.mention; as mention) {@if (mention.type === person) {<span class="rounded-md bg-brand-muted px-1 font-medium text-brand">&#64;{{ mention.label }}</span>} @else {<a [routerLink]="link(mention)" [title]="mention.type" class="font-medium text-brand hover:underline">{{ mention.label }}</a>}} @else {{{ part.text }}}}`
})
export class MentionTextComponent {
  readonly text = input('');
  protected readonly person = PERSON;
  protected readonly parts = computed(() => readMentions(this.text())
    .map(part => typeof part === 'string' ? { text: part, mention: null } : { text: '', mention: part }));

  protected link(mention: Mention): string[] {
    return ['/', DESK_ROUTE, APP_ROUTE, mention.type, mention.id];
  }
}
