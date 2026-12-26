import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { form, FormField, FormRoot, readonly, SchemaPath } from '@angular/forms/signals';
import { HttpClient } from '@angular/common/http';
import { RouterLink } from '@angular/router';
import { firstValueFrom } from 'rxjs';
import { DESK_ROUTE, USERS_ROUTE } from '../../utils/constants/routes.const';
import { silentHttpContext } from '../../core/interceptors/http-context-tokens';

const CONNECTION = [
  { key: 'url', label: 'Directory address', placeholder: 'ldaps://192.168.0.10:636' },
  { key: 'base', label: 'Base DN', placeholder: 'DC=example,DC=org' },
  { key: 'bind-user', label: 'Lookup account', placeholder: 'reader@example.org' }
] as const;
const IDENTITY = [
  { key: 'source', label: 'Identity source', placeholder: 'ad' },
  { key: 'tenant', label: 'Workspace', placeholder: 'default' },
  { key: 'search-base', label: 'Search subtree (optional)', placeholder: 'OU=People' },
  { key: 'user-filter', label: 'User filter', placeholder: '(&(objectClass=user)(!(objectClass=computer))(mail=*))' }
] as const;
const TEXTS = [...CONNECTION, ...IDENTITY].map(field => field.key);
const SWITCHES = ['enabled', 'domain-scope'] as const;
type Check = { host: string; port: number; certificateName: string | null; issuer: string; fingerprint: string; expires: string;
  issuerTrusted: boolean; nameMatchesAddress: boolean; ready: boolean; pinnedName: string | null; suggestedUrl: string | null };
type Settings = Record<typeof TEXTS[number] | 'bind-password', string> & Record<typeof SWITCHES[number], boolean>;
type Saved = Record<string, unknown>;
type SyncStatus = { supported: boolean; nextRun?: string; scheduled?: boolean;
  last?: { status: string; started: string; changed: string; error?: string; result?: Record<string, unknown> } };

@Component({
  selector: 'app-ad-settings', imports: [FormField, FormRoot, RouterLink], changeDetection: ChangeDetectionStrategy.OnPush,
  host: {class: 'flex-1 overflow-auto'},
  template: `
  <section class="mx-auto w-full max-w-5xl p-5 md:p-8">
    <a [routerLink]="users" class="text-sm text-muted-foreground">‹ Users</a>
    <header class="my-6 flex flex-wrap items-center justify-between gap-4">
      <div><h1 class="text-2xl font-semibold">Directory authentication</h1><p class="mt-1 text-sm text-muted-foreground">Active: {{ activeEnabled() ? 'AD enabled' : 'AD disabled' }}</p></div>
      <div class="flex gap-2">
        <button type="button" class="bb-btn" (click)="checkConnection()" [disabled]="checking() || !loaded() || !form.url().value().trim()">{{ checking() ? 'Checking…' : 'Check connection' }}</button>
        <button type="submit" form="ad-settings" [disabled]="busy() || !loaded()" class="bb-btn bb-btn-primary">Save settings</button>
      </div>
    </header>
    @if (error()) { <p role="alert" class="mb-5 rounded-lg border border-destructive/30 p-4 text-sm text-destructive">{{ error() }}</p> }
    @if (message()) { <p role="status" class="mb-5 rounded-lg border border-brand/30 bg-brand/5 p-4 text-sm">{{ message() }}</p> }
    @if (pending()) {
      <form (submit)="$event.preventDefault(); applyNow(confirmInput.value); confirmInput.value = ''"
        class="mb-5 rounded-lg border border-amber-300 bg-amber-50 p-4 text-sm dark:border-amber-700 dark:bg-amber-950/40">
        <p class="font-medium">Saved settings are not in use yet.</p>
        <p class="mt-1 text-muted-foreground">Apply them now, or restart the server. Enter your password to confirm; applying is recorded under Activity. People already signed in stay signed in.</p>
        <div class="mt-3 flex flex-wrap items-center gap-2">
          <input #confirmInput type="password" autocomplete="current-password" aria-label="Your password" placeholder="Your password" class="bb-input w-64" [disabled]="applying()" />
          <button type="submit" class="bb-btn bb-btn-primary" [disabled]="applying()">{{ applying() ? 'Applying…' : 'Apply now' }}</button>
        </div>
      </form>
    }
    @if (overridden().length) { <p class="mb-5 text-sm text-muted-foreground">Deployment overrides: {{ overridden().join(', ') }}. Change these in the deployment configuration.</p> }
    @if (loaded()) {
      <form id="ad-settings" [formRoot]="form" autocomplete="off" class="space-y-5">
        <fieldset [disabled]="busy()" class="rounded-xl border border-border bg-card p-6">
          <legend class="px-2 text-sm font-semibold">Connection</legend>
          <label class="mb-6 flex items-center gap-2 text-sm"><input type="checkbox" [formField]="form.enabled" />Enable native AD authentication</label>
          <div class="grid gap-5 sm:grid-cols-2">
            @for (field of connection; track field.key) {
              <label class="block text-sm">{{ field.label }}<input [formField]="form[field.key]" [placeholder]="field.placeholder" class="bb-input mt-2" /></label>
            }
            <label class="block text-sm">Lookup password<input type="password" autocomplete="new-password" [formField]="form['bind-password']" [placeholder]="passwordManaged() ? 'Managed by deployment' : hasPassword() ? 'Unchanged' : 'Enter lookup password'" class="bb-input mt-2" /></label>
          </div>
          @if (check(); as c) {
          <div class="mt-5 border-t border-border pt-5 text-sm">
              <div class="rounded-lg border p-4" [class.border-brand]="c.ready" [class.border-amber-300]="!c.ready">
                <p class="font-medium">{{ c.ready ? 'Secure and trusted.' : 'Reached ' + c.host + ':' + c.port + '. Confirm before signing in works:' }}</p>
                <dl class="mt-3 grid grid-cols-[9rem_1fr] gap-x-3 gap-y-1 text-muted-foreground">
                  <dt>Certificate for</dt><dd class="text-foreground">{{ c.certificateName }}</dd>
                  <dt>Issued by</dt><dd>{{ c.issuer }}</dd>
                  <dt>Expires</dt><dd>{{ day(c.expires) }}</dd>
                  <dt>Fingerprint</dt><dd class="break-all font-mono text-xs">{{ c.fingerprint }}</dd>
                </dl>
                @if (!c.ready) {
                  <form (submit)="$event.preventDefault(); confirmTrust(c, trustPassword.value); trustPassword.value = ''" class="mt-4 space-y-3">
                    @if (!c.issuerTrusted) {
                      <p>Trust this issuer for directory connections.</p>
                    }
                    @if (!c.nameMatchesAddress) {
                      <p>The certificate is for {{ c.certificateName }}, not {{ c.host }}:</p>
                      @if (c.suggestedUrl) {
                        <label class="flex items-start gap-2"><input type="radio" name="name" [checked]="useName()" (change)="useName.set(true)" />
                          <span>Use <b>{{ c.suggestedUrl }}</b> instead of {{ form.url().value() }}</span></label>
                      }
                      <label class="flex items-start gap-2"><input type="radio" name="name" [checked]="!useName() || !c.suggestedUrl" (change)="useName.set(false)" />
                        <span>Keep {{ c.host }}</span></label>
                    }
                    <div class="flex flex-wrap items-center gap-2">
                      <input #trustPassword type="password" autocomplete="current-password" aria-label="Your password" placeholder="Your password" class="bb-input w-64" [disabled]="trusting()" />
                      <button type="submit" class="bb-btn bb-btn-primary" [disabled]="trusting()">{{ trusting() ? 'Confirming…' : 'Confirm' }}</button>
                    </div>
                  </form>
                }
              </div>
          </div>
          }
        </fieldset>
        <fieldset [disabled]="busy()" class="rounded-xl border border-border bg-card p-6">
          <legend class="px-2 text-sm font-semibold">Identity and search</legend>
          <div class="grid gap-5 sm:grid-cols-2">
            @for (field of identity; track field.key) {
              <label class="block text-sm">{{ field.label }}<input [formField]="form[field.key]" [placeholder]="field.placeholder" class="bb-input mt-2" /></label>
            }
          </div>
          <div class="mt-6 space-y-4 text-sm">
            <label class="flex items-center gap-2"><input type="checkbox" [formField]="form['domain-scope']" />Restrict searches to this domain</label>
          </div>
        </fieldset>
      </form>
      <section class="mt-5 rounded-xl border border-border bg-card p-6 text-sm">
        <div class="flex flex-wrap items-center justify-between gap-3">
          <h2 class="font-semibold">Sync</h2>
          <div class="flex gap-2">
            <button type="button" class="bb-btn" (click)="loadSync()" [disabled]="syncing()">Refresh</button>
            <button type="button" class="bb-btn bb-btn-primary" (click)="syncNow()" [disabled]="syncing() || !sync()?.supported || !activeEnabled()">{{ syncing() ? 'Starting…' : 'Sync now' }}</button>
          </div>
        </div>
        @if (sync(); as s) {
          @if (!s.supported || !activeEnabled()) { <p class="mt-3 text-muted-foreground">Sync starts once directory sign-in is on and applied.</p> }
          <dl class="mt-3 grid grid-cols-[8rem_1fr] gap-x-3 gap-y-1 text-muted-foreground">
            <dt>Last sync</dt><dd class="text-foreground">{{ lastSyncText(s) }}</dd>
            @if (s.last?.error) { <dt>Error</dt><dd class="text-destructive">{{ s.last?.error }}</dd> }
            <dt>Next sync</dt><dd>{{ s.nextRun && s.scheduled ? day(s.nextRun, true) : 'Not scheduled' }}</dd>
          </dl>
        }
      </section>
    }
  </section>`
})
export class AdSettingsComponent {
  private readonly http = inject(HttpClient);
  readonly users = ['/', DESK_ROUTE, USERS_ROUTE];
  private readonly loading = signal(true);
  readonly loaded = signal(false); readonly error = signal(''); readonly message = signal('');
  readonly activeEnabled = signal(false); readonly hasPassword = signal(false); readonly passwordManaged = signal(false); readonly overridden = signal<string[]>([]);
  readonly pending = signal(false); readonly applying = signal(false);
  readonly sync = signal<SyncStatus | null>(null); readonly syncing = signal(false);
  readonly check = signal<Check | null>(null); readonly checking = signal(false); readonly trusting = signal(false); readonly useName = signal(true);
  readonly connection = CONNECTION;
  readonly identity = IDENTITY;
  private readonly settings = signal<Settings>({
    enabled: false, url: '', base: '', 'bind-user': '', 'bind-password': '', source: '', tenant: '', 'search-base': '',
    'user-filter': '', 'domain-scope': false
  });
  readonly form = form(this.settings, path => {
    for (const key of TEXTS) readonly(path[key] as SchemaPath<string>, () => this.overridden().includes(key));
    readonly(path['bind-password'], () => this.passwordManaged());
  }, { name: 'directory', submission: { action: () => this.save() } });
  readonly busy = computed(() => this.loading() || this.form().submitting());

  constructor() { void this.load(); void this.loadSync(); }

  private apply(result: Saved) {
    const texts = Object.fromEntries(TEXTS.map(key => [key, String(result[key] ?? '')]));
    const switches = Object.fromEntries(SWITCHES.map(key => [key, String(result[key]) === 'true']));
    this.settings.set({ ...texts, ...switches, 'bind-password': '' } as Settings);
    this.hasPassword.set(!!result['hasBindPassword']); this.passwordManaged.set(!!result['passwordManagedByDeployment']); this.activeEnabled.set(!!result['activeEnabled']);
    this.overridden.set((result['overriddenFields'] as string[]) ?? []); this.loaded.set(true);
    this.pending.set(!!result['restartRequired']);
  }

  /** Puts the saved settings into use without a restart, after the person enters their password again. */
  async applyNow(password: string) {
    if (!password) { this.error.set('Enter your password to apply the settings.'); return; }
    this.error.set(''); this.message.set(''); this.applying.set(true);
    try {
      this.apply(await firstValueFrom(this.http.post<Saved>('/api/authentication/ad-settings/apply', { password }, { context: silentHttpContext() })));
      this.message.set('Settings applied. Sign-ins from now on use them.');
    } catch (failure) {
      const status = (failure as { status?: number }).status;
      this.error.set(status === 429 ? 'Too many tries. Wait a little, then try again.'
        : status === 403 ? 'That password is not right.' : 'Could not apply the settings. The server log has the details.');
    } finally { this.applying.set(false); }
  }

  day(value: string, time = false) {
    return new Date(value).toLocaleString('en-GB', { day: 'numeric', month: 'short', year: 'numeric', ...(time ? { hour: '2-digit', minute: '2-digit' } : {}) });
  }

  lastSyncText(s: SyncStatus) {
    const last = s.last; if (!last) return 'Never';
    const when = this.day(last.changed || last.started, true);
    const r = last.result ?? {};
    if (last.status === 'COMPLETED') return `${when}: ${r['processed'] ?? 0} people brought up to date, ${r['disabled'] ?? 0} disabled` + (r['note'] ? `. ${r['note']}` : '');
    if (last.status === 'FAILED') return `${when}: failed`;
    return `Running since ${this.day(last.started, true)}`;
  }

  async loadSync() {
    try { this.sync.set(await firstValueFrom(this.http.get<SyncStatus>('/api/users/sync', { context: silentHttpContext() }))); } catch { this.sync.set(null); }
  }

  async syncNow() {
    this.error.set(''); this.message.set(''); this.syncing.set(true);
    try {
      await firstValueFrom(this.http.post('/api/users/sync', {}, { context: silentHttpContext() }));
      this.message.set('Sync started. Refresh to see how it went.');
      await this.loadSync();
    } catch (failure) {
      this.error.set((failure as { status?: number }).status === 409 ? 'A sync is already running.' : problemText(failure) ?? 'Could not start a sync.');
    } finally { this.syncing.set(false); }
  }

  /** Shows what the directory at the entered address presents; nothing is trusted or saved. */
  async checkConnection() {
    this.error.set(''); this.message.set(''); this.check.set(null); this.checking.set(true);
    try {
      this.check.set(await firstValueFrom(this.http.post<Check>('/api/authentication/ad-settings/check', { url: this.settings().url }, { context: silentHttpContext() })));
      this.useName.set(true);
    } catch (failure) {
      this.error.set(problemText(failure) ?? 'Could not reach the directory. Check the address and that the port is open from the server.');
    } finally { this.checking.set(false); }
  }

  /** Trusts the issuer and, by the person's choice, uses the certificate's name or keeps the IP checked against it. */
  async confirmTrust(c: Check, password: string) {
    if (!password) { this.error.set('Enter your password to confirm.'); return; }
    this.error.set(''); this.message.set(''); this.trusting.set(true);
    const switchUrl = !c.nameMatchesAddress && !!c.suggestedUrl && this.useName();
    try {
      const result = await firstValueFrom(this.http.post<Saved>('/api/authentication/ad-settings/trust', {
        url: this.settings().url, fingerprint: c.fingerprint, password,
        certificateName: c.certificateName ?? '', address: switchUrl ? c.suggestedUrl : ''
      }, { context: silentHttpContext() }));
      this.apply(result);
      this.check.set(null);
      this.message.set(`Trusted ${String(result['trusted'] ?? 'the certificate')}. Saved and in use.`);
    } catch (failure) {
      const status = (failure as { status?: number }).status;
      this.error.set(status === 429 ? 'Too many tries. Wait a little, then try again.'
        : status === 403 ? 'That password is not right.' : problemText(failure) ?? 'Could not trust the certificate. The server log has the details.');
    } finally { this.trusting.set(false); }
  }

  private async load() {
    try { this.apply(await firstValueFrom(this.http.get<Saved>('/api/authentication/ad-settings'))); }
    catch { this.error.set('Directory settings are unavailable or you do not have permission.'); }
    finally { this.loading.set(false); }
  }

  // The failure is not handed to the form: it would count as invalid and block another try with the same values.
  private async save() {
    this.error.set(''); this.message.set('');
    try {
      const body = Object.fromEntries(Object.entries(this.settings()).map(([key, value]) => [key, String(value)]));
      this.apply(await firstValueFrom(this.http.put<Saved>('/api/authentication/ad-settings', body)));
      this.message.set('Settings saved.');
    } catch { this.error.set('Could not save. Check the LDAPS endpoint, base DN and required fields.'); }
  }
}

function problemText(failure: unknown): string | null {
  const body = (failure as { error?: { detail?: string; message?: string } }).error;
  return body?.detail || body?.message || null;
}
