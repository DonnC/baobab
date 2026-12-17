import { Menu, MenuItem, MenuTrigger } from '@angular/aria/menu';
import { ChangeDetectionStrategy, Component, computed, effect, input, output, viewChild } from '@angular/core';

import { IconComponent, IconName } from '../icon/icon.component';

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
  selector: 'app-menu',
  imports: [Menu, MenuItem, MenuTrigger, IconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { class: 'relative block' },
  template: `
    <button type="button" ngMenuTrigger [menu]="list" [disabled]="disabled()" [title]="hint() || label()"
      [attr.aria-label]="label()" [class]="buttonClass()"><ng-content /></button>
    <div class="absolute right-0 top-full z-20 mt-2 min-w-44 rounded-lg border border-border bg-card shadow-lg" [class.hidden]="!list.visible()">
      <ng-content select="[menuHeader]" />
      <div ngMenu #list="ngMenu" [attr.aria-label]="label()" (itemSelected)="$event?.run()" class="p-2">
        @for (choice of shown(); track choice.label) {
        <div ngMenuItem [value]="choice" [searchTerm]="choice.label" [class.text-destructive]="choice.danger" [class.text-foreground]="!choice.danger"
          class="flex cursor-pointer items-center gap-2 whitespace-nowrap rounded-md px-3 py-2 text-xs outline-hidden data-[active=true]:bg-accent">
          <app-icon [name]="choice.icon" [size]="14"></app-icon>
          {{ choice.label }}
        </div>
        }
      </div>
    </div>
  `
})
export class MenuComponent {
  readonly label = input.required<string>();
  readonly hint = input('');
  readonly choices = input.required<MenuChoice[]>();
  readonly disabled = input(false);
  readonly buttonClass = input('flex h-8 w-8 items-center justify-center rounded-md text-muted-foreground transition-colors hover:bg-accent hover:text-foreground disabled:opacity-50');
  readonly opened = output<void>();

  protected readonly shown = computed(() => this.choices().filter(choice => choice.show !== false));
  private readonly trigger = viewChild.required(MenuTrigger);

  constructor() {
    effect(() => { if (this.trigger().expanded()) this.opened.emit(); });
  }
}
