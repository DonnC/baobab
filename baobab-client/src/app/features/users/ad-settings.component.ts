import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { HttpClient } from '@angular/common/http';
import { RouterLink } from '@angular/router';
import { firstValueFrom } from 'rxjs';
import { APP_ROUTE, DESK_ROUTE } from '../../utils/constants/routes.const';

@Component({
  selector: 'app-ad-settings', imports: [FormsModule, RouterLink], changeDetection: ChangeDetectionStrategy.OnPush,
  host: {class: 'flex-1 overflow-auto'},
  template: `
  <section class="mx-auto w-full max-w-5xl p-5 md:p-8">
    <a [routerLink]="users" class="text-sm text-muted-foreground">‹ Users</a>
    <header class="my-6 flex flex-wrap items-center justify-between gap-4">
      <div><h1 class="text-2xl font-semibold">Directory authentication</h1><p class="mt-1 text-sm text-muted-foreground">Active: {{ activeEnabled() ? 'AD enabled' : 'AD disabled' }}</p></div>
      <button type="submit" form="ad-settings" [disabled]="busy() || !loaded()" class="rounded-lg bg-brand px-4 py-2 text-sm font-medium text-white disabled:opacity-50">Save settings</button>
    </header>
    @if (error()) { <p role="alert" class="mb-5 rounded-lg border border-destructive/30 p-4 text-sm text-destructive">{{ error() }}</p> }
    @if (message()) { <p role="status" class="mb-5 rounded-lg border border-brand/30 bg-brand/5 p-4 text-sm">{{ message() }}</p> }
    @if (overridden().length) { <p class="mb-5 text-sm text-muted-foreground">Deployment overrides: {{ overridden().join(', ') }}. Change these in the deployment configuration.</p> }
    @if (loaded()) {
      <form id="ad-settings" (ngSubmit)="save()" autocomplete="off" class="space-y-5">
        <fieldset [disabled]="busy()" class="rounded-xl border border-border bg-card p-6">
          <legend class="px-2 text-sm font-semibold">Connection</legend>
          <label class="mb-6 flex items-center gap-2 text-sm"><input type="checkbox" name="enabled" [ngModel]="values['enabled'] === 'true'" (ngModelChange)="setBoolean('enabled',$event)" />Enable native AD authentication</label>
          <div class="grid gap-5 sm:grid-cols-2">
            @for (field of connection; track field.key) {
              <label class="block text-sm">{{ field.label }}<input [name]="field.key" [(ngModel)]="values[field.key]" [placeholder]="field.placeholder" [readOnly]="overridden().includes(field.key)" class="mt-2 w-full rounded-lg border border-border bg-background px-3 py-2" /></label>
            }
            <label class="block text-sm">Lookup password<input name="directory-bind-password" type="password" autocomplete="new-password" [(ngModel)]="password" [readOnly]="passwordManaged()" [placeholder]="passwordManaged() ? 'Managed by deployment' : hasPassword() ? 'Unchanged' : 'Enter lookup password'" class="mt-2 w-full rounded-lg border border-border bg-background px-3 py-2" /></label>
          </div>
        </fieldset>
        <fieldset [disabled]="busy()" class="rounded-xl border border-border bg-card p-6">
          <legend class="px-2 text-sm font-semibold">Identity and search</legend>
          <div class="grid gap-5 sm:grid-cols-2">
            @for (field of identity; track field.key) {
              <label class="block text-sm">{{ field.label }}<input [name]="field.key" [(ngModel)]="values[field.key]" [placeholder]="field.placeholder" [readOnly]="overridden().includes(field.key)" class="mt-2 w-full rounded-lg border border-border bg-background px-3 py-2" /></label>
            }
          </div>
          <div class="mt-6 space-y-4 text-sm">
            <label class="flex items-center gap-2"><input type="checkbox" name="domain-scope" [ngModel]="values['domain-scope'] === 'true'" (ngModelChange)="setBoolean('domain-scope',$event)" />Restrict searches to this domain</label>
            <label class="flex items-center gap-2"><input type="checkbox" name="provision-on-login" [ngModel]="values['provision-on-login'] === 'true'" (ngModelChange)="setBoolean('provision-on-login',$event)" />Create a local user after verified AD login</label>
          </div>
        </fieldset>
        <p class="text-sm text-muted-foreground">Restart the server to apply. Certificates are managed in the server trust store. Custom authentication providers take precedence. Identity source identifies existing links; keep it stable.</p>
      </form>
    }
  </section>`
})
export class AdSettingsComponent {
  private readonly http = inject(HttpClient);
  readonly users = ['/', DESK_ROUTE, APP_ROUTE, 'User'];
  readonly busy = signal(false); readonly loaded = signal(false); readonly error = signal(''); readonly message = signal('');
  readonly activeEnabled = signal(false); readonly hasPassword = signal(false); readonly passwordManaged = signal(false); readonly overridden = signal<string[]>([]);
  values: Record<string,string> = {}; password = '';
  readonly connection = [{key:'url',label:'LDAPS endpoint',placeholder:'ldaps://directory.example.org:636'}, {key:'base',label:'Base DN',placeholder:'DC=example,DC=org'}, {key:'bind-user',label:'Lookup account',placeholder:'reader@example.org'}];
  readonly identity = [{key:'source',label:'Identity source',placeholder:'ad'}, {key:'tenant',label:'Workspace',placeholder:'default'}, {key:'search-base',label:'Search subtree (optional)',placeholder:'OU=People'}, {key:'user-filter',label:'User filter',placeholder:'(&(objectClass=user)(!(objectClass=computer))(mail=*))'}];
  constructor() { void this.load(); }
  setBoolean(key:string,value:boolean) { this.values[key] = String(value); }
  private apply(result: Record<string,unknown>) {
    for (const field of [...this.connection,...this.identity]) this.values[field.key] = String(result[field.key] ?? '');
    for (const key of ['enabled','domain-scope','provision-on-login']) this.values[key] = String(result[key]);
    this.hasPassword.set(!!result['hasBindPassword']);this.passwordManaged.set(!!result['passwordManagedByDeployment']); this.activeEnabled.set(!!result['activeEnabled']);
    this.overridden.set((result['overriddenFields'] as string[]) ?? []); this.password='';this.loaded.set(true);
    this.message.set(result['restartRequired'] ? 'Settings saved. Restart the server to apply.' : '');
  }
  async load() {
    this.busy.set(true);
    try { this.apply(await firstValueFrom(this.http.get<Record<string,unknown>>('/api/authentication/ad-settings'))); }
    catch { this.error.set('Directory settings are unavailable or you do not have permission.'); }
    finally { this.busy.set(false); }
  }
  async save() {
    this.busy.set(true);this.error.set('');this.message.set('');
    try {
      const result = await firstValueFrom(this.http.put<Record<string,unknown>>('/api/authentication/ad-settings', {...this.values, 'bind-password': this.password}));
      this.apply(result); this.message.set('Settings saved. Restart the server to apply.');
    } catch { this.error.set('Could not save. Check the LDAPS endpoint, base DN and required fields.'); }
    finally { this.busy.set(false); }
  }
}
