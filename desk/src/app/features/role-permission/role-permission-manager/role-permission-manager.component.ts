import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { toSignal } from '@angular/core/rxjs-interop';
import { firstValueFrom } from 'rxjs';

import { BaobabHttpService } from '../../../data-access/api/baobab-http.service';
import { SchemaCacheService } from '../../../data-access/cache/schema-cache.service';
import { BaobabDocument } from '../../../data-access/models/baobab-api.models';
import { IconComponent, IconName } from '../../../shared/ui/icon/icon.component';
import { APP_ROUTE, DESK_ROUTE } from '../../../utils/constants/routes.const';

type Flag = 'has_read' | 'has_write' | 'has_create' | 'has_delete' | 'can_design';
type Flags = Record<Flag, boolean>;
type Coverage = 'all' | 'some' | 'none';

interface RoleOption { id: string; name: string; }
interface DocumentOption { name: string; module: string; }
interface Rule { id?: string; flags: Flags; actions?: string[]; }
interface ModuleGroup { module: string; documents: DocumentOption[]; }

const FLAGS: ReadonlyArray<{ key: Flag; icon: IconName; label: string }> = [
  { key: 'has_read', icon: 'eye', label: 'Read' },
  { key: 'has_write', icon: 'pencil', label: 'Edit' },
  { key: 'has_create', icon: 'file-plus', label: 'Create' },
  { key: 'has_delete', icon: 'trash', label: 'Delete' },
  { key: 'can_design', icon: 'pencil-ruler', label: 'Design' }
];
const NO_FLAGS: Flags = { has_read: false, has_write: false, has_create: false, has_delete: false, can_design: false };
const MODULE_KEY = 'module:';

/**
 * One role at a time, every document at once. Each click saves straight away; saves for the
 * same rule run one after another and collapse, so fast clicking never creates duplicate rules.
 */
@Component({
  selector: 'app-role-permission-manager',
  imports: [RouterLink, IconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: {
    class: 'flex min-h-0 flex-1 flex-col overflow-hidden'
  },
  template: `
    <section class="flex min-h-0 flex-1 overflow-hidden bg-background">
      <aside class="flex w-60 shrink-0 flex-col border-r border-border bg-card">
        <div class="flex items-center gap-2 border-b border-border px-3 py-2.5">
          <app-icon name="search" [size]="14" class="text-muted-foreground"></app-icon>
          <input class="min-w-0 flex-1 bg-transparent text-sm outline-hidden placeholder:text-muted-foreground"
            placeholder="Roles" aria-label="Search roles"
            [value]="roleQuery()" (input)="roleQuery.set($any($event.target).value)">
          <a [routerLink]="['/', deskRoute, appRoute, 'Role', 'new']" title="New role" aria-label="New role"
            class="flex h-7 w-7 items-center justify-center rounded-md text-muted-foreground hover:bg-accent hover:text-foreground">
            <app-icon name="plus" [size]="15"></app-icon>
          </a>
        </div>
        <nav class="flex-1 overflow-y-auto p-1.5" aria-label="Roles">
          @for (role of visibleRoles(); track role.id) {
            <button type="button" (click)="selectRole(role.id)" [attr.aria-current]="role.id === roleId()"
              class="flex w-full items-center gap-2 rounded-md px-2.5 py-2 text-left text-sm transition-colors"
              [class]="role.id === roleId() ? 'bg-brand-muted font-medium text-brand' : 'text-foreground hover:bg-accent'">
              <app-icon name="shield-check" [size]="15" class="shrink-0 opacity-70"></app-icon>
              <span class="truncate">{{ role.name }}</span>
            </button>
          } @empty {
            <p class="px-2.5 py-6 text-center text-xs text-muted-foreground">No roles match.</p>
          }
        </nav>
      </aside>

      <div class="flex min-w-0 flex-1 flex-col">
        <header class="flex shrink-0 items-center gap-3 border-b border-border bg-card px-5 py-2.5">
          <h1 class="truncate text-base font-semibold text-foreground">{{ selectedRoleName() || 'Permissions' }}</h1>
          <span class="flex h-6 w-6 items-center justify-center text-muted-foreground" aria-live="polite"
            [title]="saving() ? 'Saving' : !canEdit() ? 'View only: you cannot change permissions' : 'All changes saved'">
            @if (saving()) {
              <app-icon name="loader" [size]="14" class="animate-spin"></app-icon>
            } @else if (!canEdit()) {
              <app-icon name="lock" [size]="14"></app-icon>
            } @else if (roleId()) {
              <app-icon name="check" [size]="14" class="text-brand"></app-icon>
            }
          </span>

          <div class="ml-auto flex items-center gap-1.5">
            <label class="flex w-56 items-center gap-2 rounded-md border border-border bg-background px-2.5 py-1.5">
              <app-icon name="search" [size]="14" class="text-muted-foreground"></app-icon>
              <input class="min-w-0 flex-1 bg-transparent text-sm outline-hidden placeholder:text-muted-foreground"
                placeholder="Documents" aria-label="Search documents"
                [value]="documentQuery()" (input)="documentQuery.set($any($event.target).value)">
            </label>
            <button type="button" (click)="grantedOnly.set(!grantedOnly())" [attr.aria-pressed]="grantedOnly()"
              [title]="grantedOnly() ? 'Show every document' : 'Show only documents this role can use'"
              class="flex h-8 w-8 items-center justify-center rounded-md transition-colors"
              [class]="grantedOnly() ? 'bg-brand-muted text-brand' : 'text-muted-foreground hover:bg-accent hover:text-foreground'">
              <app-icon name="key-round" [size]="15"></app-icon>
            </button>
            <a [routerLink]="['/', deskRoute, appRoute, 'RolePermission', 'list']" title="Every rule as a list"
              aria-label="Every rule as a list"
              class="flex h-8 w-8 items-center justify-center rounded-md text-muted-foreground hover:bg-accent hover:text-foreground">
              <app-icon name="list" [size]="15"></app-icon>
            </a>
          </div>
        </header>

        <div class="min-h-0 flex-1 overflow-auto">
          @if (!roleId()) {
            <div class="flex h-full flex-col items-center justify-center gap-2 text-muted-foreground">
              <app-icon name="shield-check" [size]="32" class="opacity-40"></app-icon>
              <p class="text-sm">Pick a role.</p>
            </div>
          } @else if (loading()) {
            <div class="flex justify-center py-20 text-muted-foreground">
              <app-icon name="loader" [size]="20" class="animate-spin"></app-icon>
            </div>
          } @else {
            <table class="w-full text-sm [&_button:disabled]:cursor-default [&_button:disabled]:hover:bg-transparent">
              <thead class="sticky top-0 z-10 bg-card shadow-[0_1px_0_var(--border)]">
                <tr>
                  <th class="px-5 py-2 text-left text-xs font-medium text-muted-foreground">Document</th>
                  @for (flag of flags; track flag.key) {
                    <th class="w-16 px-1 py-1.5">
                      <button type="button" (click)="toggleMany(visibleDocuments(), flag.key)" [disabled]="!canEdit()"
                        [title]="flag.label + ': every document shown'"
                        class="mx-auto flex flex-col items-center gap-0.5 rounded-md px-2 py-1 text-muted-foreground hover:bg-accent hover:text-foreground">
                        <app-icon [name]="flag.icon" [size]="15"></app-icon>
                        <span class="text-[10px] font-medium">{{ flag.label }}</span>
                      </button>
                    </th>
                  }
                  @if (hasActions()) {
                    <th class="px-3 py-1.5 text-left">
                      <span class="flex items-center gap-1 text-muted-foreground"
                        title="The document's own actions, such as approve: click one to grant it">
                        <app-icon name="zap" [size]="15"></app-icon>
                        <span class="text-[10px] font-medium">Actions</span>
                      </span>
                    </th>
                  }
                </tr>
              </thead>
              @for (group of groups(); track group.module) {
                <tbody class="border-b border-border">
                  <tr class="bg-muted">
                    <td class="px-3 py-1.5">
                      <div class="flex items-center gap-1.5">
                        <button type="button" (click)="toggleCollapsed(group.module)"
                          [title]="isCollapsed(group.module) ? 'Expand' : 'Collapse'"
                          class="flex h-6 w-6 items-center justify-center rounded-md text-muted-foreground hover:bg-accent">
                          <app-icon [name]="isCollapsed(group.module) ? 'chevron-right' : 'chevron-down'" [size]="14"></app-icon>
                        </button>
                        <span class="text-xs font-semibold uppercase tracking-wide text-muted-foreground">{{ group.module }}</span>
                        <span class="text-[11px] text-muted-foreground opacity-70">{{ group.documents.length }}</span>
                        <button type="button" (click)="toggleModuleDesign(group.module)" [disabled]="!canEdit()"
                          [attr.aria-pressed]="moduleDesign(group.module)"
                          [title]="moduleDesign(group.module)
                            ? 'Designs every ' + group.module + ' document, including new ones. Click to remove.'
                            : 'Let this role design every ' + group.module + ' document, including new ones'"
                          class="ml-1 flex h-6 items-center gap-1 rounded-md px-1.5 text-[11px] transition-colors"
                          [class]="moduleDesign(group.module) ? 'bg-brand-muted text-brand' : 'text-muted-foreground opacity-50 hover:bg-accent hover:opacity-100'">
                          <app-icon name="pencil-ruler" [size]="13"></app-icon>
                          @if (moduleDesign(group.module)) { <span>Module</span> }
                        </button>
                      </div>
                    </td>
                    @for (flag of flags; track flag.key) {
                      <td class="px-1 py-1 text-center">
                        @let coverage = coverageOf(group.documents, flag.key);
                        <button type="button" (click)="toggleMany(group.documents, flag.key)" [disabled]="!canEdit()"
                          [title]="flag.label + ': ' + (coverage === 'all' ? 'remove from' : 'grant to') + ' every ' + group.module + ' document shown'"
                          class="mx-auto flex h-6 w-6 items-center justify-center rounded-md transition-colors"
                          [class]="coverage === 'all' ? 'bg-brand-muted text-brand'
                            : coverage === 'some' ? 'text-brand ring-1 ring-brand/30' : 'text-muted-foreground opacity-30 hover:bg-accent hover:opacity-80'">
                          <app-icon [name]="flag.icon" [size]="13"></app-icon>
                        </button>
                      </td>
                    }
                    @if (hasActions()) { <td></td> }
                  </tr>
                  @if (!isCollapsed(group.module)) {
                    @for (document of group.documents; track document.name) {
                      <tr class="border-t border-border hover:bg-muted">
                        <td class="truncate py-1.5 pl-12 pr-3 text-foreground">{{ document.name }}</td>
                        @for (flag of flags; track flag.key) {
                          @let on = flagOf(document.name, flag.key);
                          <td class="px-1 py-1 text-center">
                            <button type="button" (click)="toggle(document, flag.key)" [attr.aria-pressed]="on" [disabled]="!canEdit()"
                              [attr.aria-label]="flag.label + ' ' + document.name"
                              [title]="(on ? 'Can ' : 'Cannot ') + flag.label.toLowerCase() + ' ' + document.name"
                              class="mx-auto flex h-7 w-7 items-center justify-center rounded-md transition-colors"
                              [class]="on ? 'bg-brand-muted text-brand ring-1 ring-emerald-600/25' : 'text-muted-foreground opacity-25 hover:bg-accent hover:opacity-70'">
                              <app-icon [name]="flag.icon" [size]="14"></app-icon>
                            </button>
                          </td>
                        }
                        @if (hasActions()) {
                          <td class="px-3 py-1">
                            <div class="flex flex-wrap items-center gap-1">
                              @for (action of actionsOf(document.name); track action) {
                                @let granted = actionOf(document.name, action);
                                <button type="button" (click)="toggleAction(document, action)" [attr.aria-pressed]="granted"
                                  [disabled]="!canEdit()" [attr.aria-label]="action + ' ' + document.name"
                                  [title]="(granted ? 'Can ' : 'Cannot ') + action + ' ' + document.name"
                                  class="rounded-md px-1.5 py-0.5 text-[11px] font-medium transition-colors"
                                  [class]="granted ? 'bg-brand-muted text-brand ring-1 ring-emerald-600/25' : 'text-muted-foreground opacity-40 hover:bg-accent hover:opacity-80'">
                                  {{ action }}
                                </button>
                              }
                            </div>
                          </td>
                        }
                      </tr>
                    }
                  }
                </tbody>
              } @empty {
                <tbody>
                  <tr><td [attr.colspan]="flags.length + (hasActions() ? 2 : 1)" class="py-16 text-center text-sm text-muted-foreground">
                    {{ grantedOnly() ? 'This role has no permissions yet.' : 'No documents match.' }}
                  </td></tr>
                </tbody>
              }
            </table>
          }
        </div>
      </div>
    </section>
  `
})
export class RolePermissionManagerComponent {
  private readonly http = inject(BaobabHttpService);
  private readonly status = toSignal(inject(SchemaCacheService).getSystemStatus(), { initialValue: null });

  protected readonly deskRoute = DESK_ROUTE;
  protected readonly appRoute = APP_ROUTE;
  protected readonly flags = FLAGS;

  protected readonly roles = signal<RoleOption[]>([]);
  protected readonly roleId = signal('');
  protected readonly roleQuery = signal('');
  protected readonly documentQuery = signal('');
  protected readonly grantedOnly = signal(false);
  protected readonly loading = signal(false);
  private readonly documents = signal<DocumentOption[]>([]);
  /** Each document's own actions, from its methods; most documents have none. */
  private readonly documentActions = signal<Record<string, string[]>>({});
  protected readonly hasActions = computed(() => Object.keys(this.documentActions()).length > 0);
  private readonly rules = signal<ReadonlyMap<string, Rule>>(new Map());
  private readonly collapsed = signal<ReadonlySet<string>>(new Set());
  private readonly inFlight = signal<ReadonlySet<string>>(new Set());
  private readonly dirty = new Set<string>();

  /** Without the right to change rules the grid is shown, not offered. */
  protected readonly canEdit = computed(() => {
    const rights = this.status()?.security?.documents?.['RolePermission'];
    return !!rights && rights.create && rights.write && rights.delete;
  });
  protected readonly saving = computed(() => this.inFlight().size > 0);
  protected readonly selectedRoleName = computed(() => this.roles().find(role => role.id === this.roleId())?.name ?? '');
  protected readonly visibleRoles = computed(() => {
    const query = this.roleQuery().trim().toLowerCase();
    return query ? this.roles().filter(role => role.name.toLowerCase().includes(query)) : this.roles();
  });
  protected readonly visibleDocuments = computed(() => {
    const query = this.documentQuery().trim().toLowerCase();
    const rules = this.rules();
    return this.documents().filter(document =>
      (!query || document.name.toLowerCase().includes(query) || document.module.toLowerCase().includes(query))
      && (!this.grantedOnly() || isGranted(rules.get(document.name))));
  });
  protected readonly groups = computed<ModuleGroup[]>(() => {
    const byModule = new Map<string, DocumentOption[]>();
    for (const document of this.visibleDocuments()) {
      byModule.set(document.module, [...(byModule.get(document.module) ?? []), document]);
    }
    return [...byModule].sort(([a], [b]) => a.localeCompare(b)).map(([module, documents]) => ({ module, documents }));
  });

  constructor() {
    this.http.getList('Role', { limit: 1000 }).subscribe(rows => {
      const roles = rows
        .map(row => ({ id: String(row['id'] ?? ''), name: String(row['role_name'] ?? row['name'] ?? '') }))
        .filter(role => role.id && role.name)
        .sort((a, b) => a.name.localeCompare(b.name));
      this.roles.set(roles);
      if (!this.roleId() && roles.length) this.selectRole(roles[0].id);
    });
    this.http.getAllDocumentActions().subscribe(actions => this.documentActions.set(actions ?? {}));
    this.http.getLookupOptions('/api/core/document/Document/options', '', 100).subscribe(response => {
      const items = (response.items ?? []) as Array<Record<string, unknown>>;
      this.documents.set(items
        .map(item => ({ name: String(item['id'] ?? ''), module: String(item['description'] || 'other') }))
        .filter(document => document.name)
        .sort((a, b) => a.name.localeCompare(b.name)));
    });
  }

  protected selectRole(roleId: string): void {
    if (roleId === this.roleId()) return;
    this.roleId.set(roleId);
    void this.loadRules();
  }

  protected flagOf(documentType: string, flag: Flag): boolean {
    return this.rules().get(documentType)?.flags[flag] ?? false;
  }

  protected actionsOf(documentType: string): string[] {
    return this.documentActions()[documentType] ?? [];
  }

  protected actionOf(documentType: string, action: string): boolean {
    return this.rules().get(documentType)?.actions?.includes(action) ?? false;
  }

  /** Granting an action lets the role see the record too, as the server does. */
  protected toggleAction(document: DocumentOption, action: string): void {
    const rule = this.rules().get(document.name);
    const current = rule?.actions ?? [];
    const granted = current.includes(action);
    const actions = granted ? current.filter(item => item !== action) : [...current, action].sort();
    const flags = { ...(rule?.flags ?? NO_FLAGS) };
    if (!granted) flags.has_read = true;
    this.rules.update(rules => new Map(rules).set(document.name, { ...rule, flags, actions }));
    this.schedule(document.name);
  }

  protected moduleDesign(module: string): boolean {
    return this.rules().get(MODULE_KEY + module)?.flags.can_design ?? false;
  }

  protected coverageOf(documents: DocumentOption[], flag: Flag): Coverage {
    const granted = documents.filter(document => this.flagOf(document.name, flag)).length;
    return granted === 0 ? 'none' : granted === documents.length ? 'all' : 'some';
  }

  protected isCollapsed(module: string): boolean {
    return this.collapsed().has(module);
  }

  protected toggleCollapsed(module: string): void {
    this.collapsed.update(current => {
      const next = new Set(current);
      if (!next.delete(module)) next.add(module);
      return next;
    });
  }

  protected toggle(document: DocumentOption, flag: Flag): void {
    this.apply([document], flag, !this.flagOf(document.name, flag));
  }

  /** Grants the permission to every document given, or takes it away when they all have it already. */
  protected toggleMany(documents: DocumentOption[], flag: Flag): void {
    if (documents.length) this.apply(documents, flag, this.coverageOf(documents, flag) !== 'all');
  }

  protected toggleModuleDesign(module: string): void {
    const key = MODULE_KEY + module;
    this.updateRule(key, { ...NO_FLAGS, can_design: !this.moduleDesign(module) });
    this.schedule(key);
  }

  private apply(documents: DocumentOption[], flag: Flag, value: boolean): void {
    for (const document of documents) {
      const flags = { ...(this.rules().get(document.name)?.flags ?? NO_FLAGS), [flag]: value };
      // Mirrors the server: editing or deleting a record means reading it first.
      if (value && (flag === 'has_write' || flag === 'has_delete')) flags.has_read = true;
      if (!value && flag === 'has_read') flags.has_write = flags.has_delete = false;
      this.updateRule(document.name, flags);
      // Actions let the role see the record, so taking read away takes them too.
      if (!value && flag === 'has_read') {
        this.rules.update(current => new Map(current).set(document.name, { ...current.get(document.name)!, actions: [] }));
      }
      this.schedule(document.name);
    }
  }

  private updateRule(key: string, flags: Flags): void {
    this.rules.update(current => new Map(current).set(key, { ...current.get(key), flags }));
  }

  /** At most one request per rule in flight; clicks made meanwhile are sent together afterwards. */
  private schedule(key: string): void {
    const roleId = this.roleId();
    const slot = `${roleId}|${key}`;
    this.dirty.add(slot);
    if (this.inFlight().has(slot)) return;
    this.setInFlight(slot, true);
    void (async () => {
      try {
        while (this.dirty.delete(slot)) {
          await this.persist(roleId, key);
        }
      } catch {
        // The interceptor has already explained the failure; show what the server really holds.
        this.dirty.delete(slot);
        if (roleId === this.roleId()) await this.loadRules();
      } finally {
        this.setInFlight(slot, false);
      }
    })();
  }

  private async persist(roleId: string, key: string): Promise<void> {
    const rule = roleId === this.roleId() ? this.rules().get(key) : undefined;
    if (!rule) return;
    const isModule = key.startsWith(MODULE_KEY);
    if (!isGranted(rule)) {
      if (!rule.id) return;
      await firstValueFrom(this.http.deleteDocument('RolePermission', rule.id));
      if (roleId === this.roleId()) this.setRuleId(key, undefined);
      return;
    }
    const payload: Record<string, unknown> = { ...rule.flags, has_access: true };
    if (!isModule) payload['actions'] = (rule.actions ?? []).join('\n');
    if (rule.id) {
      await firstValueFrom(this.http.updateDocument('RolePermission', rule.id, payload));
      return;
    }
    const target = isModule ? { module: key.slice(MODULE_KEY.length) } : { document_type: key };
    const created = await firstValueFrom(this.http.createDocument('RolePermission', { role: roleId, ...target, ...payload }));
    if (roleId === this.roleId()) this.setRuleId(key, ruleIdOf(created));
  }

  private setRuleId(key: string, id: string | undefined): void {
    this.rules.update(current => {
      const rule = current.get(key);
      return rule ? new Map(current).set(key, { ...rule, id }) : current;
    });
  }

  private setInFlight(key: string, active: boolean): void {
    this.inFlight.update(current => {
      const next = new Set(current);
      if (active) next.add(key); else next.delete(key);
      return next;
    });
  }

  private async loadRules(): Promise<void> {
    const roleId = this.roleId();
    this.loading.set(true);
    try {
      const rows = await firstValueFrom(this.http.getList('RolePermission', { role: roleId, limit: 1000 }));
      if (roleId !== this.roleId()) return;
      const rules = new Map<string, Rule>();
      for (const row of rows) {
        const documentType = String(row['document_type'] ?? '');
        const key = documentType || (row['module'] ? MODULE_KEY + row['module'] : '');
        if (key) rules.set(key, { id: ruleIdOf(row), flags: flagsOf(row), actions: actionsOf(row) });
      }
      this.rules.set(rules);
    } finally {
      if (roleId === this.roleId()) this.loading.set(false);
    }
  }
}

function flagsOf(row: BaobabDocument): Flags {
  const flags = { ...NO_FLAGS };
  for (const { key } of FLAGS) flags[key] = row[key] === true || row[key] === 1 || row[key] === '1';
  return flags;
}

function hasAny(flags: Flags | undefined): boolean {
  return !!flags && FLAGS.some(({ key }) => flags[key]);
}

function isGranted(rule: Rule | undefined): boolean {
  return !!rule && (hasAny(rule.flags) || !!rule.actions?.length);
}

function actionsOf(row: BaobabDocument): string[] {
  return String(row['actions'] ?? '').split(/[,\n]/).map(action => action.trim().toLowerCase()).filter(Boolean).sort();
}

function ruleIdOf(row: BaobabDocument): string {
  return String(row['name'] ?? row['id']);
}
