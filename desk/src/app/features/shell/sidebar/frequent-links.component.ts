import { ChangeDetectionStrategy, Component, computed, inject, input, signal } from '@angular/core';
import { RouterLink, RouterLinkActive } from '@angular/router';
import { BbIcon } from '@baobab/ui-angular';

import { UsageService } from '../../../core/usage/usage.service';
import { APP_ROUTE, DESK_ROUTE } from '../../../utils/constants/routes.const';

const FOLDED_KEY = 'baobab.desk.sidebar.frequent-folded';
/** At most this many: the group is a shortcut, not a second sidebar. */
export const FREQUENT_SHOWN = 5;

/**
 * The document types this person opens most, above the sidebar's own groups, which never move. Hidden until they have
 * opened two types, so a new person sees the plain sidebar. Reads the list Desk already holds for the top-bar search.
 */
@Component({
  selector: 'app-frequent-links',
  imports: [RouterLink, RouterLinkActive, BbIcon],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (links().length >= 2) {
      @if (!collapsed()) {
      <button type="button" (click)="toggle()"
        class="flex w-full items-center gap-2 px-2 pb-1 pt-3 text-[10px] font-semibold uppercase tracking-widest text-sidebar-foreground opacity-40 transition-opacity hover:opacity-70">
        <span class="flex-1 text-left">Frequent</span>
        <bb-icon [name]="folded() ? 'chevron-right' : 'chevron-down'" [size]="12"></bb-icon>
      </button>
      } @else {
      <div class="my-1.5 border-t border-sidebar-border opacity-40"></div>
      }
      @if (collapsed() || !folded()) {
      @for (link of links(); track link.documentType) {
      <a [routerLink]="['/', deskRoute, appRoute, link.documentType]" routerLinkActive="bg-slate-800/60 text-white" [title]="link.label"
        class="flex w-full items-center gap-2.5 rounded-md px-2 py-1.5 text-xs text-sidebar-foreground opacity-70 transition-colors hover:bg-sidebar-accent hover:text-sidebar-accent-foreground hover:opacity-100"
        [class.justify-center]="collapsed()">
        <bb-icon name="file-text" [size]="16"></bb-icon>
        @if (!collapsed()) { <span class="flex-1 truncate text-left">{{ link.label }}</span> }
      </a>
      }
      }
    }
  `
})
export class FrequentLinksComponent {
  private readonly usage = inject(UsageService);
  readonly collapsed = input(false);
  protected readonly deskRoute = DESK_ROUTE;
  protected readonly appRoute = APP_ROUTE;
  protected readonly folded = signal(readFolded());
  protected readonly links = computed(() => this.usage.mine().slice(0, FREQUENT_SHOWN));

  constructor() {
    this.usage.loadMine();
  }

  protected toggle(): void {
    this.folded.update(folded => !folded);
    try { localStorage.setItem(FOLDED_KEY, String(this.folded())); } catch { /* private mode: it just isn't remembered */ }
  }
}

function readFolded(): boolean {
  try { return localStorage.getItem(FOLDED_KEY) === 'true'; } catch { return false; }
}
