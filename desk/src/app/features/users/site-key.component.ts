import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { DatePipe } from '@angular/common';
import { RouterLink } from '@angular/router';
import { firstValueFrom } from 'rxjs';
import { DESK_ROUTE, USERS_ROUTE } from '../../utils/constants/routes.const';
import { silentHttpContext } from '../../core/interceptors/http-context-tokens';

interface KeyState { id: string; current: boolean; inUse: boolean }
interface Status {
  currentKey: string | null; source: string; rotatable: boolean; keys: KeyState[];
  latest: { job: string; rotatedAt: string; fromKey: string; toKey: string; by: string } | null;
}

/** The site key that encrypts stored secrets: rotate to a new one, retire old ones. Key ids only, never key material. */
@Component({
  selector: 'app-site-key', imports: [RouterLink, DatePipe], changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="mx-auto max-w-3xl space-y-6 p-6">
      <div>
        <a [routerLink]="usersLink" class="text-sm text-muted-foreground hover:underline">Users</a>
        <h1 class="mt-1 text-2xl font-semibold tracking-tight text-foreground">Site key</h1>
        <p class="mt-1 text-sm text-muted-foreground">Encrypts stored secrets such as passwords and API keys. Rotate it on a schedule, when someone who had it leaves, or if it may have been exposed.</p>
      </div>
      @if (error()) { <p role="alert" class="rounded border border-destructive/40 bg-destructive/10 p-3 text-sm text-destructive">{{ error() }}</p> }
      @if (notice()) { <p role="status" class="rounded border border-border bg-muted p-3 text-sm">{{ notice() }}</p> }
      @if (status(); as s) {
        <section class="rounded-lg border border-border p-4">
          <h2 class="font-medium">Keys</h2>
          <p class="mt-1 text-sm text-muted-foreground">Kept in {{ s.source }}.</p>
          <ul class="mt-3 divide-y divide-border text-sm">
            @for (key of s.keys; track key.id) {
              <li class="flex items-center justify-between py-2">
                <code>{{ key.id }}</code>
                <span class="text-muted-foreground">{{ key.current ? 'Current: encrypts new secrets' : key.inUse ? 'Still opens stored secrets' : 'No longer used' }}</span>
              </li>
            }
          </ul>
          @if (s.latest; as last) {
            <p class="mt-3 text-sm text-muted-foreground">Last rotated {{ last.rotatedAt | date:'medium' }} by {{ last.by }}, from {{ last.fromKey }} to {{ last.toKey }}.</p>
          }
        </section>
        <form (submit)="$event.preventDefault(); run(action(), password.value); password.value = ''" class="flex flex-wrap items-center gap-2">
          <input #password type="password" autocomplete="current-password" aria-label="Your password" placeholder="Your password" class="bb-input w-64" [disabled]="busy()">
          <button type="submit" class="bb-btn bb-btn-primary" [disabled]="busy()" (click)="action.set('rotate')">{{ s.rotatable ? 'Rotate key' : 'Encrypt with current key' }}</button>
          <button type="submit" class="bb-btn" [disabled]="busy() || !hasUnused()" (click)="action.set('retire')">Retire unused keys</button>
        </form>
        <p class="text-sm text-muted-foreground">
          @if (s.rotatable) { Rotating makes a new key at once; stored secrets move to it in the background, and System Managers are told when that finishes. }
          @else { The key comes from the deployment (BAOBAB_SECRET_KEY): set the new key there, keep the old one as a file in the key folder, restart, then encrypt with the current key here. }
          Retiring moves keys nothing uses any more out of the key folder. Both are recorded under Activity.
        </p>
      } @else if (!error()) { <p class="text-sm text-muted-foreground">Loading…</p> }
    </div>`,
})
export class SiteKeyComponent {
  private readonly http = inject(HttpClient);
  protected readonly usersLink = ['/', DESK_ROUTE, USERS_ROUTE];
  protected readonly status = signal<Status | null>(null);
  protected readonly error = signal('');
  protected readonly notice = signal('');
  protected readonly busy = signal(false);
  protected readonly action = signal<'rotate' | 'retire'>('rotate');

  constructor() { this.load(); }

  protected hasUnused() { return (this.status()?.keys ?? []).some(key => !key.inUse); }

  private async load() {
    try {
      this.status.set(await firstValueFrom(this.http.get<Status>('/api/system/secret-keys', { context: silentHttpContext() })));
    } catch (failure: unknown) {
      this.error.set((failure as { status?: number })?.status === 403 ? 'Only a System Manager of the main workspace can manage the site key.' : 'Could not load the site key.');
    }
  }

  protected async run(action: 'rotate' | 'retire', password: string) {
    this.error.set(''); this.notice.set('');
    if (!password) { this.error.set('Enter your password to confirm.'); return; }
    this.busy.set(true);
    try {
      const result = await firstValueFrom(this.http.post<{ job?: string; retired?: string[] }>(`/api/system/secret-keys/${action}`, { password }, { context: silentHttpContext() }));
      this.notice.set(action === 'rotate'
        ? 'Rotated. Stored secrets are being encrypted with the new key in the background; you will get a notification when it finishes.'
        : (result.retired?.length ? `Retired ${result.retired.join(', ')}.` : 'No key could be retired: every key is still used.'));
      await this.load();
    } catch (failure: unknown) {
      const problem = failure as { status?: number; error?: { detail?: string } };
      this.error.set(problem.status === 403 ? (problem.error?.detail ?? 'That password is not right.')
        : problem.error?.detail ?? 'That did not work. The server log has the details.');
    } finally { this.busy.set(false); }
  }
}
