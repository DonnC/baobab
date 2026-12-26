import { ChangeDetectionStrategy, Component, input } from '@angular/core';
import { BbAvatar, BbDatetime, BbIcon, IconName } from '@baobab/ui-angular';

/** A small mark on an entry's avatar: what kind of event it was. */
export interface FeedBadge {
  icon: IconName;
  /** Background and text classes for the mark. */
  class: string;
}

/**
 * One entry in a side panel's feed: who, what, when, then the entry's own content.
 * Shared by Activity, Comments and Approval so every panel reads the same way.
 */
@Component({
  selector: 'app-feed-entry',
  imports: [BbAvatar, BbDatetime, BbIcon],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { class: 'flex items-start gap-2.5' },
  template: `
    <span class="relative mt-0.5 shrink-0" [title]="actor() ?? ''">
      @if (actor()) {
        <bb-avatar [name]="actor()" [size]="24" />
      } @else {
        <span class="flex h-6 w-6 items-center justify-center rounded-full bg-brand-muted text-brand"><bb-icon name="plus" [size]="12" /></span>
      }
      @if (badge(); as mark) {
        <span class="absolute -bottom-1 -right-1.5 flex h-3 w-3 items-center justify-center rounded-full ring-2 ring-card" [class]="mark.class" aria-hidden="true">
          <bb-icon [name]="mark.icon" [size]="8" />
        </span>
      }
    </span>
    <div class="min-w-0 flex-1">
      <p class="text-[11px] leading-4">
        <span class="font-semibold text-foreground">{{ label() }}</span>
        @if (action()) { <span class="font-medium" [class]="actionClass()"> {{ action() }}</span> }
      </p>
      <p class="mb-1.5 text-[10px] leading-4 text-muted-foreground">@if (context()) { {{ context() }} &middot; }<bb-datetime [value]="at()" /></p>
      <ng-content />
    </div>
  `
})
export class FeedEntryComponent {
  /** Name or email for the avatar; empty shows a plain mark. */
  readonly actor = input<string | null | undefined>(null);
  /** The bold name shown first. */
  readonly label = input.required<string>();
  readonly action = input<string | null>(null);
  readonly actionClass = input('text-muted-foreground');
  /** A short place or step shown before the time. */
  readonly context = input<string | null>(null);
  readonly at = input.required<string>();
  readonly badge = input<FeedBadge | null>(null);
}
