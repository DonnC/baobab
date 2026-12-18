import { ChangeDetectionStrategy, Component, computed, inject, input } from '@angular/core';
import { Router, RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { BbAvatar, BbBrokenPart, BbIcon, BbMenu, MenuChoice } from '@baobab/ui-angular';

import { Session } from '../core/session';
import { NewTask } from '../tasks/new-task';
import { TaskDetails } from '../tasks/task-details';

/** The frame around every page. `?task=TSK-1` opens that task over any of them, and `?task=new` a new one. */
@Component({
  selector: 'app-shell',
  imports: [BbAvatar, BbBrokenPart, BbIcon, BbMenu, NewTask, RouterLink, RouterLinkActive, RouterOutlet, TaskDetails],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <header class="sticky top-0 z-10 border-b border-border bg-card">
      <div class="mx-auto flex max-w-6xl flex-wrap items-center gap-x-6 px-4">
        <a class="flex h-14 items-center gap-2 text-sm font-semibold" routerLink="/">
          <span class="text-brand"><bb-icon name="check-check" [size]="18" /></span> Task operations
        </a>
        <nav class="order-last flex w-full gap-1 overflow-x-auto sm:order-none sm:w-auto sm:flex-1" aria-label="Main">
          @for (page of pages; track page.path) {
            <a class="border-b-2 border-transparent px-3 py-4 text-sm whitespace-nowrap text-muted-foreground hover:text-foreground"
              [routerLink]="page.path" routerLinkActive="border-brand! text-foreground!" ariaCurrentWhenActive="page"
              [routerLinkActiveOptions]="{ exact: page.path === '/' }">{{ page.label }}</a>
          }
        </nav>
        <bb-menu class="ml-auto" label="Your account" buttonClass="flex items-center" [choices]="account">
          <bb-avatar [name]="name()" [size]="28" />
          <p class="border-b border-border px-5 py-3 text-xs" menuHeader>{{ name() }}</p>
        </bb-menu>
      </div>
    </header>
    <main class="mx-auto max-w-6xl px-4 py-8">
      @boundary { <router-outlet /> } @error { <bb-broken-part (retry)="$reset()" /> }
    </main>
    @if (task() === 'new') {
      <app-new-task (closed)="show($event)" />
    } @else if (task(); as name) {
      <app-task-details [name]="name" (closed)="show()" />
    }
  `,
})
export class Shell {
  /** From the address, so a link to a task can be shared. */
  readonly task = input<string>();

  private readonly session = inject(Session);
  private readonly router = inject(Router);
  protected readonly name = computed(() => this.session.user()?.displayName || this.session.user()?.username || '');
  protected readonly pages = [
    { path: '/', label: 'Overview' },
    { path: '/tasks', label: 'Tasks' },
    { path: '/projects', label: 'Projects' },
    { path: '/build', label: 'Build your own' },
  ];
  protected readonly account: MenuChoice[] = [
    { label: 'Open Desk', icon: 'external-link', run: () => window.open(this.session.deskUrl(), '_blank', 'noopener') },
    { label: 'Sign out', icon: 'log-out', run: () => this.session.signOut() },
  ];

  protected show(task?: string): void {
    void this.router.navigate([], { queryParams: { task: task || null }, queryParamsHandling: 'merge', replaceUrl: true });
  }
}
