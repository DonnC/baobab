import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { form, FormField, FormRoot, readonly, SchemaPath } from '@angular/forms/signals';
import { HttpClient } from '@angular/common/http';
import { RouterLink } from '@angular/router';
import { firstValueFrom } from 'rxjs';
import { DESK_ROUTE, USERS_ROUTE } from '../../utils/constants/routes.const';
import { silentHttpContext } from '../../core/interceptors/http-context-tokens';

const CONNECTION = [
  { key: 'url', label: 'LDAPS endpoint', placeholder: 'ldaps://directory.example.org:636' },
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
const SWITCHES = ['enabled', 'domain-scope', 'provision-on-login'] as const;
type Settings = Record<typeof TEXTS[number] | 'bind-password', string> & Record<typeof SWITCHES[number], boolean>;
type Saved = Record<string, unknown>;

@Component({
  selector: 'app-ad-settings', imports: [FormField, FormRoot, RouterLink], changeDetection: ChangeDetectionStrategy.OnPush,
  host: {class: 'flex-1 overflow-auto'},
  template: `
  <section class="mx-auto w-full max-w-5xl p-5 md:p-8">
    <a [routerLink]="users" class="text-sm text-muted-foreground">‹ Users</a>
    <header class="my-6 flex flex-wrap items-center justify-between gap-4">
      <div><h1 class="text-2xl font-semibold">Directory authentication</h1><p class="mt-1 text-sm text-muted-foreground">Active: {{ activeEnabled() ? 'AD enabled' : 'AD disabled' }}</p></div>
      <button type="submit" form="ad-settings" [disabled]="busy() || !loaded()" class="bb-btn bb-btn-primary">Save settings</button>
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
            <label class="flex items-center gap-2"><input type="checkbox" [formField]="form['provision-on-login']" />Create a local user after verified AD login</label>
          </div>
        </fieldset>
        <p class="text-sm text-muted-foreground">After saving, apply the settings here or restart the server. Certificates are managed in the server trust store. Custom authentication providers take precedence. Identity source identifies existing links; keep it stable.</p>
      </form>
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
  readonly connection = CONNECTION;
  readonly identity = IDENTITY;
  private readonly settings = signal<Settings>({
    enabled: false, url: '', base: '', 'bind-user': '', 'bind-password': '', source: '', tenant: '', 'search-base': '',
    'user-filter': '', 'domain-scope': false, 'provision-on-login': false
  });
  readonly form = form(this.settings, path => {
    for (const key of TEXTS) readonly(path[key] as SchemaPath<string>, () => this.overridden().includes(key));
    readonly(path['bind-password'], () => this.passwordManaged());
  }, { name: 'directory', submission: { action: () => this.save() } });
  readonly busy = computed(() => this.loading() || this.form().submitting());

  constructor() { void this.load(); }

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
