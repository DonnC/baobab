import { ChangeDetectionStrategy, Component, inject, input, resource, signal } from '@angular/core';
import { FormField, FormRoot, form, required } from '@angular/forms/signals';
import { Router } from '@angular/router';
import { BbIcon } from '@baobab/ui-angular';

import { Session, problem } from '../core/session';

@Component({
  selector: 'app-sign-in',
  imports: [BbIcon, FormField, FormRoot],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <main class="grid min-h-dvh place-items-center p-4">
      <form class="bb-card w-full max-w-sm p-8" [formRoot]="form">
        <p class="flex items-center gap-2 text-sm font-semibold text-brand"><bb-icon name="check-check" [size]="18" /> Task operations</p>
        <h1 class="mt-6 text-xl font-semibold">Sign in</h1>
        <p class="mt-1 text-sm text-muted-foreground">Use your Baobab account.</p>

        @if (problem() || session.notice(); as text) {
          <p class="mt-4 rounded-md bg-destructive-muted p-3 text-sm text-destructive" role="alert">{{ text }}</p>
        }

        <label class="bb-label mt-5" for="username">Email or username</label>
        <input class="bb-input" id="username" autocomplete="username" [formField]="form.username" />
        <label class="bb-label mt-4" for="password">Password</label>
        <input class="bb-input" id="password" type="password" autocomplete="current-password" [formField]="form.password" />
        <details class="mt-4 text-xs text-muted-foreground">
          <summary class="cursor-pointer">Workspace</summary>
          <input class="bb-input mt-2" aria-label="Workspace" [formField]="form.tenant" />
        </details>

        <button class="bb-btn bb-btn-primary mt-6 w-full" type="submit" [disabled]="form().submitting()">
          {{ form().submitting() ? 'Signing in…' : 'Sign in' }}
        </button>
        @if (clientId.hasValue() && clientId.value()) {
          <button class="bb-btn mt-3 w-full" type="button" (click)="session.signInWithBaobab(clientId.value())">Sign in with Baobab</button>
        }
      </form>
    </main>
  `,
})
export class SignIn {
  /** Where to go afterwards, from the address. */
  readonly next = input<string>();

  protected readonly session = inject(Session);
  private readonly router = inject(Router);
  private readonly account = signal({ username: '', password: '', tenant: 'default' });
  protected readonly problem = signal('');
  protected readonly form = form(this.account, path => {
    required(path.username);
    required(path.password);
    required(path.tenant);
  }, { name: 'sign-in', submission: { action: () => this.signIn() } });
  /** Offered only when an administrator has set the portal up for it. */
  protected readonly clientId = resource({ loader: () => this.session.clientId() });

  private async signIn(): Promise<undefined> {
    const { username, password, tenant } = this.account();
    this.problem.set('');
    try {
      await this.session.signIn(username, password, tenant);
      await this.router.navigateByUrl(this.next() ?? '/');
    } catch (error) {
      this.problem.set(problem(error));
      this.account.update(account => ({ ...account, password: '' }));
    }
    return undefined;
  }
}
