import { Menu, MenuItem, MenuTrigger } from '@angular/aria/menu';
import { ChangeDetectionStrategy, Component, computed, effect, input, output, viewChild } from '@angular/core';

import { BbIcon, IconName } from './icon.js';

export interface MenuChoice {
  label: string;
  icon: IconName;
  run: () => unknown;
  danger?: boolean;
  /** False leaves it out. */
  show?: boolean;
}

/** A button that opens a list of commands. Its content is the button's; `[menuHeader]` is shown above the list. */
@Component({
  selector: 'bb-menu',
  imports: [Menu, MenuItem, MenuTrigger, BbIcon],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styles: `
    :host { position: relative; display: block; }
    .panel { position: absolute; top: 100%; z-index: 20; min-width: 176px; margin-top: 8px; border: 1px solid rgb(var(--bb-border)); border-radius: var(--bb-radius-lg); background: rgb(var(--bb-card)); box-shadow: var(--bb-shadow); }
    .panel.end { right: 0; }
    .panel.start { left: 0; }
    .panel.closed { display: none; }
    .list { padding: 8px; }
    .choice { display: flex; align-items: center; gap: 8px; padding: 8px 12px; border-radius: var(--bb-radius); color: rgb(var(--bb-foreground)); font-size: 12px; line-height: 16px; white-space: nowrap; outline: none; cursor: pointer; }
    .choice.danger { color: rgb(var(--bb-destructive)); }
    .choice[data-active=true] { background: rgb(var(--bb-accent)); }
  `,
  template: `
    <button type="button" ngMenuTrigger [menu]="list" [disabled]="disabled()" [title]="hint() || label()"
      [attr.aria-label]="label()" [class]="buttonClass()"><ng-content /></button>
    <div class="panel" [class]="align()" [class.closed]="!list.visible()">
      <ng-content select="[menuHeader]" />
      <div ngMenu #list="ngMenu" [attr.aria-label]="label()" (itemSelected)="$event?.run()" class="list">
        @for (choice of shown(); track choice.label) {
        <div ngMenuItem [value]="choice" [searchTerm]="choice.label" [class.danger]="choice.danger" class="choice">
          <bb-icon [name]="choice.icon" [size]="14"></bb-icon>
          {{ choice.label }}
        </div>
        }
      </div>
    </div>
  `
})
export class BbMenu {
  readonly label = input.required<string>();
  readonly hint = input('');
  readonly choices = input.required<MenuChoice[]>();
  readonly disabled = input(false);
  /** Which edge of the button the list lines up with. */
  readonly align = input<'start' | 'end'>('end');
  readonly buttonClass = input('bb-btn bb-btn-ghost bb-btn-icon');
  readonly opened = output<void>();

  protected readonly shown = computed(() => this.choices().filter(choice => choice.show !== false));
  private readonly trigger = viewChild.required(MenuTrigger);

  constructor() {
    effect(() => { if (this.trigger().expanded()) this.opened.emit(); });
  }
}
