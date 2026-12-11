import { ChangeDetectionStrategy, Component, DestroyRef, inject, signal } from '@angular/core';
import { UserApiCredentialsComponent } from './user-api-credentials.component';
import { SetPasswordDialogComponent } from './set-password-dialog.component';
import { ActivityPanelComponent } from '../document-view/activity-panel/activity-panel.component';
import { DatePipe } from '@angular/common';
import { HttpClient } from '@angular/common/http';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { combineLatest, firstValueFrom, map } from 'rxjs';
import { takeUntilDestroyed, toSignal } from '@angular/core/rxjs-interop';
import { BaobabHttpService } from '../../data-access/api/baobab-http.service';
import { BaobabDocument } from '../../data-access/models/baobab-api.models';
import { IconComponent } from '../../shared/ui/icon/icon.component';
import { OverlayManagerService } from '../../shared/ui/dialog/overlay-manager.service';
import { ShellStateService } from '../shell/shell-state.service';
import { silentHttpContext } from '../../core/interceptors/http-context-tokens';
import { APP_ROUTE, CORE_DOCUMENTS_ROUTE, CUSTOMIZE_ROUTE, DESK_ROUTE } from '../../utils/constants/routes.const';
import { canCustomizeDocument } from '../../utils/helpers/workspace-catalog.helper';

interface Provider { canManageAuthentication: boolean; source: string; capabilities: string[]; canWrite: boolean; canCreate: boolean; canSync: boolean; }
const USERS_API = '/api/users';

@Component({
  selector: 'app-users', imports: [RouterLink, IconComponent, DatePipe, UserApiCredentialsComponent, ActivityPanelComponent, SetPasswordDialogComponent],
  templateUrl: './users.component.html', changeDetection: ChangeDetectionStrategy.OnPush,
  host: {class: 'flex min-h-0 flex-1 flex-col overflow-auto'}
})
export class UsersComponent {
  private readonly api = inject(BaobabHttpService);
  private readonly shellStatus = inject(ShellStateService).status$;
  private readonly canReadRoles = toSignal(this.shellStatus.pipe(map(status => !!status?.security?.documents?.['Role']?.read)), {initialValue: false});
  readonly canCustomize = toSignal(this.shellStatus.pipe(map(status => canCustomizeDocument('User', 'core', status))), {initialValue: false});
  readonly roleNames = signal<Record<string,string>>({});
  private readonly http = inject(HttpClient);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly overlays = inject(OverlayManagerService);
  private readonly destroy = inject(DestroyRef);
  readonly name = signal('');
  readonly query = signal('');
  readonly status = signal('');
  readonly apiFilter = signal('');
  readonly page = signal(0);
  readonly rows = signal<BaobabDocument[]>([]);
  readonly record = signal<BaobabDocument | null>(null);
  readonly provider = signal<Provider | null>(null);
  readonly total = signal<number | null>(null);
  readonly busy = signal(false);
  readonly saving = signal(false);
  readonly error = signal('');
  readonly activityOpen = signal(false);
  readonly passwordDialogOpen = signal(false);
  readonly passwordSet = signal(false);
  readonly activityLabels = {client_auth_enabled: 'API access enabled', client_id: 'API key', client_secret_hash: 'API secret', client_secret_rotated_at: 'Secret rotated at', client_label: 'API label', login_enabled: 'Interactive login'};
  readonly job = signal('');
  readonly pageSize = 25;
  readonly authenticationLink = ['/', DESK_ROUTE, 'authentication', 'directory'];
  readonly listLink = ['/', DESK_ROUTE, APP_ROUTE, 'User'];
  readonly defaultLink = ['/', DESK_ROUTE, CORE_DOCUMENTS_ROUTE, 'User'];
  readonly addLink = ['/', DESK_ROUTE, 'new', 'User'];
  readonly customizeLink = ['/', DESK_ROUTE, CUSTOMIZE_ROUTE, 'User'];
  private revision = 0;
  constructor() {
    combineLatest([this.route.paramMap, this.route.queryParamMap]).pipe(takeUntilDestroyed(this.destroy)).subscribe(([params, query]) => {
      this.name.set(params.get('name') ?? ''); this.job.set(''); this.record.set(null);
      this.query.set((query.get('q') ?? '').slice(0, 200));
      this.status.set(['Active','Disabled','Invited','Locked'].includes(query.get('status') ?? '') ? query.get('status')! : '');
      this.apiFilter.set(['true','false'].includes(query.get('api') ?? '') ? query.get('api')! : '');
      this.page.set(Math.max(0, Math.min(100000, Math.floor(Number(query.get('page')) || 1) - 1)));
      void this.refresh();
    });
    this.destroy.onDestroy(() => { ++this.revision; });
  }
  async refresh() {
    const revision = ++this.revision;
    this.busy.set(true); this.error.set('');
    try {
      const provider = await firstValueFrom(this.http.get<Provider>(`${USERS_API}/provider`));
      if (revision !== this.revision) return;
      this.provider.set(provider);
      if (this.name()) {
        const row = await firstValueFrom(this.api.getDocument('User', this.name(), true));
        if (revision === this.revision) { this.record.set(row); await this.loadRoles([row],revision); }
      } else {
        const filters: Array<[string,string,string]> = [];
        if (this.query().trim()) filters.push(['email','like',`%${this.query().trim()}%`]);
        if (this.status()) filters.push(['status','=',this.status()]);
        if (this.apiFilter()) filters.push(['client_auth_enabled','=',this.apiFilter()]);
        const result = await firstValueFrom(this.api.getListResult('User', {limit: this.pageSize, offset: this.page()*this.pageSize,
          filters, orderBy: 'email', order: 'asc', fields: ['id','name','email','first_name','last_name','status','enabled','primary_role','client_auth_enabled']}));
        if (revision === this.revision) { this.rows.set(result.rows); this.total.set(result.total); await this.loadRoles(result.rows,revision); }
      }
    } catch (error: unknown) { if (revision === this.revision) { this.error.set(this.message(error)); this.provider.set(null); this.record.set(null); this.rows.set([]); this.total.set(null); } }
    finally { if (revision === this.revision) this.busy.set(false); }
  }
  search(query: string, status: string, api: string) { void this.router.navigate([], {relativeTo: this.route, queryParams: {q: query.trim() || null, status: status || null, api: api || null, page: null}}); }
  changePage(delta: number) { void this.router.navigate([], {relativeTo: this.route, queryParams: {page: this.page()+delta+1}, queryParamsHandling: 'merge'}); }
  recordLink(row: BaobabDocument) { return [...this.listLink, this.text(row,'name')]; }
  jobLink() { return ['/', DESK_ROUTE, APP_ROUTE, 'BackgroundJob', this.job()]; }
  defaultFormLink() { return [...this.defaultLink, this.name()]; }
  supports(capability: string) { return this.provider()?.capabilities.includes(capability) ?? false; }
  text(row: BaobabDocument, key: string): string { const value = row[key]; return value && typeof value === 'object' ? String((value as Record<string,unknown>)['label'] ?? (value as Record<string,unknown>)['name'] ?? '') : String(value ?? ''); }
  roleName(row: BaobabDocument) {
    const raw = this.text(row,'primary_role');
    return this.roleNames()[raw] || (/^[0-9a-f-]{36}$/i.test(raw) ? 'Assigned' : raw) || '—';
  }
  private async loadRoles(rows: BaobabDocument[], revision: number) {
    if (!this.canReadRoles()) return;
    const ids = [...new Set(rows.map(row => this.text(row,'primary_role')).filter(id => /^[0-9a-f-]{36}$/i.test(id)))];
    if (!ids.length) return;
    try {
      const roles = await firstValueFrom(this.http.get<BaobabDocument[]>('/api/document/Role', {params: {limit: ids.length, fields: JSON.stringify(['id','name']), filters: JSON.stringify([['id','in',ids]])}, context: silentHttpContext()}));
      if (revision === this.revision) this.roleNames.set(Object.fromEntries(roles.map(role => [String(role['id']),String(role['name'] ?? '')])));
    } catch { if (revision === this.revision) this.roleNames.set({}); }
  }
  display(row: BaobabDocument) { return this.text(row,'display_name') || `${this.text(row,'first_name')} ${this.text(row,'last_name')}`.trim() || this.text(row,'email'); }
  async toggle(field: 'enabled' | 'login_enabled') {
    const current = this.record(); if (!current) return;
    const name = this.name();
    const value = current[field] !== false;
    if (!await firstValueFrom(this.overlays.confirm(`${value ? 'Disable' : 'Enable'} ${field === 'enabled' ? 'this user' : 'interactive login'}?`))) return;
    if (name !== this.name()) return;
    await this.action(async () => { await firstValueFrom(this.api.updateDocument('User', name, {version: current['version'], [field]: !value, ...(field === 'enabled' ? {status: value ? 'Disabled' : 'Active'} : {})})); await this.refresh(); });
  }
  async synchronize(refetch = false) {
    const name = this.name();
    if (!await firstValueFrom(this.overlays.confirm(refetch ? 'Refresh this user’s directory-owned profile fields?' : 'Synchronize users from the configured identity provider?'))) return;
    if (name !== this.name()) return;
    await this.action(async () => { const result = await firstValueFrom(this.http.post<{job:string}>(refetch ? `${USERS_API}/${encodeURIComponent(name)}/refetch` : `${USERS_API}/sync`, {})); this.job.set(result.job); });
  }
  private async action(work: () => Promise<void>) {
    if (this.saving()) return; this.saving.set(true); this.error.set('');
    try { await work(); } catch (error: unknown) { this.error.set(this.message(error)); } finally { this.saving.set(false); }
  }
  private message(error: unknown): string { const e = error as {status?:number; error?:{message?:string}}; return e.status === 403 ? 'You do not have permission for this user action.' : e.error?.message || 'Could not complete the user action. Try again.'; }
}
