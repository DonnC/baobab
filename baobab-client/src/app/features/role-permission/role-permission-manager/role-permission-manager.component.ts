import { ChangeDetectionStrategy, Component, computed, effect, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { toSignal } from '@angular/core/rxjs-interop';
import { catchError, map, of, switchMap } from 'rxjs';

import { BaobabHttpService } from '../../../data-access/api/baobab-http.service';
import { BaobabDocument } from '../../../data-access/models/baobab-api.models';
import { IconComponent } from '../../../shared/ui/icon/icon.component';
import { OverlayManagerService } from '../../../shared/ui/dialog/overlay-manager.service';
import { APP_ROUTE, DESK_ROUTE, DEV_ROUTE } from '../../../utils/constants/routes.const';
import { ShellStateService } from '../../shell/shell-state.service';
import { SchemaCacheService } from '../../../data-access/cache/schema-cache.service';

@Component({
  selector: 'app-role-permission-manager',
  imports: [FormsModule, RouterLink, IconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <section class="flex min-h-0 flex-1 flex-col overflow-hidden bg-slate-50">
      <div class="flex-shrink-0 border-b border-slate-200 bg-white px-8 pb-4 pt-5">
        <div class="flex items-center justify-between">
          <div>
            <h1 class="text-xl font-semibold tracking-tight text-slate-900">Role Permissions Manager</h1>
            <p class="mt-1 text-xs text-slate-500">Configure read, write, and granular permissions for each user Role.</p>
          </div>
          <a [routerLink]="['/', deskRoute, appRoute, 'RolePermission', 'list']"
             class="flex items-center gap-1.5 rounded border border-slate-200 px-3 py-1.5 text-xs font-medium text-slate-700 transition-colors hover:bg-slate-50">
            <app-icon name="list" [size]="14"></app-icon>
            Advanced List View
          </a>
        </div>

        <div class="mt-6 flex flex-wrap items-end gap-6">
          <div class="w-64">
            <label class="mb-1.5 block text-xs font-semibold uppercase tracking-wide text-slate-500">Select Role</label>
            <select
              class="w-full rounded-md border border-slate-200 bg-white px-3 py-2 text-sm text-slate-700 outline-none transition focus:border-emerald-600 focus:ring-1 focus:ring-emerald-600"
              [(ngModel)]="selectedRole"
              (ngModelChange)="onRoleChange()">
              <option value="">-- Choose a Role --</option>
              @for (role of loadedRoles(); track role) {
                <option [value]="role">{{ role }}</option>
              }
            </select>
          </div>

          <div class="w-64">
             <label class="mb-1.5 block text-xs font-semibold uppercase tracking-wide text-slate-500">Filter Document</label>
             <select
               class="w-full rounded-md border border-slate-200 bg-white px-3 py-2 text-sm text-slate-700 outline-none transition focus:border-emerald-600 focus:ring-1 focus:ring-emerald-600 disabled:opacity-50"
               [(ngModel)]="filterDocumentType"
               [disabled]="!selectedRole()">
               <option value="">All Documents</option>
               @for (doc of loadedDocumentTypes(); track doc) {
                 <option [value]="doc">{{ doc }}</option>
               }
             </select>
          </div>
        </div>
      </div>

      <div class="min-h-0 flex-1 overflow-y-auto px-8 py-6">
        @if (!selectedRole()) {
          <div class="flex flex-col items-center justify-center rounded-xl border border-dashed border-slate-300 bg-white py-20 text-center">
            <app-icon name="lock" [size]="40" class="text-slate-300"></app-icon>
            <h3 class="mt-4 text-sm font-semibold text-slate-900">No Role Selected</h3>
            <p class="mt-1 text-xs text-slate-500">Select a role from the dropdown above to manage its permissions.</p>
          </div>
        } @else if (loading()) {
          <div class="flex items-center justify-center py-20">
            <div class="h-6 w-6 animate-spin rounded-full border-2 border-emerald-600 border-t-transparent"></div>
          </div>
        } @else {
          <div class="rounded-lg border border-slate-200 bg-white shadow-sm">
            <div class="overflow-x-auto">
              <table class="min-w-full divide-y divide-slate-200 text-sm">
                <thead>
                  <tr class="bg-slate-50">
                    <th class="px-4 py-3 text-left text-xs font-semibold uppercase tracking-wide text-slate-500">Document Type</th>
                    <th class="px-4 py-3 text-center text-xs font-semibold uppercase tracking-wide text-slate-500" title="Read Access">Read</th>
                    <th class="px-4 py-3 text-center text-xs font-semibold uppercase tracking-wide text-slate-500" title="Write/Edit Access">Write</th>
                    <th class="px-4 py-3 text-center text-xs font-semibold uppercase tracking-wide text-slate-500" title="Create Access">Create</th>
                    <th class="px-4 py-3 text-center text-xs font-semibold uppercase tracking-wide text-slate-500" title="Delete Access">Delete</th>
                    <th class="px-4 py-3 text-center text-xs font-semibold uppercase tracking-wide text-slate-500" title="Form Definition Designer">Design</th>
                    <th class="px-4 py-3 text-right"></th>
                  </tr>
                </thead>
                <tbody class="divide-y divide-slate-200 bg-white">
                  @for (perm of displayMatrix(); track perm['document_type'] || perm['documentType']) {
                    <tr class="transition-colors hover:bg-slate-50">
                      <td class="whitespace-nowrap px-4 py-3 font-semibold text-slate-700">
                        {{ perm['document_type'] || perm['documentType'] || 'All (Global)' }}
                      </td>
                      <td class="px-4 py-3 text-center">
                        <input type="checkbox"
                          class="h-4 w-4 rounded border-slate-300 accent-emerald-600"
                          [ngModel]="booleanValue(perm['has_read'] ?? perm['hasRead'])"
                          (ngModelChange)="togglePermission(perm, 'has_read', $event)">
                      </td>
                      <td class="px-4 py-3 text-center">
                        <input type="checkbox"
                          class="h-4 w-4 rounded border-slate-300 accent-emerald-600"
                          [ngModel]="booleanValue(perm['has_write'] ?? perm['hasWrite'])"
                          (ngModelChange)="togglePermission(perm, 'has_write', $event)">
                      </td>
                      <td class="px-4 py-3 text-center">
                        <input type="checkbox"
                          class="h-4 w-4 rounded border-slate-300 accent-emerald-600"
                          [ngModel]="booleanValue(perm['has_create'] ?? perm['hasCreate'])"
                          (ngModelChange)="togglePermission(perm, 'has_create', $event)">
                      </td>
                      <td class="px-4 py-3 text-center">
                        <input type="checkbox"
                          class="h-4 w-4 rounded border-slate-300 accent-emerald-600"
                          [ngModel]="booleanValue(perm['has_delete'] ?? perm['hasDelete'])"
                          (ngModelChange)="togglePermission(perm, 'has_delete', $event)">
                      </td>
                      <td class="px-4 py-3 text-center">
                        <input type="checkbox"
                          class="h-4 w-4 rounded border-slate-300 accent-emerald-600"
                          [ngModel]="booleanValue(perm['can_design'] ?? perm['canDesign'])"
                          (ngModelChange)="togglePermission(perm, 'can_design', $event)">
                      </td>
                      <td class="px-4 py-3 text-right">
                        @if (perm['name'] || perm['id']) {
                          <button type="button" (click)="deleteRule(perm)"
                            title="Reset Document Rules"
                            class="inline-flex h-7 w-7 items-center justify-center rounded text-slate-400 transition hover:bg-rose-50 hover:text-rose-600">
                            <app-icon name="trash" [size]="14"></app-icon>
                          </button>
                        } @else {
                          <span class="text-[10px] uppercase font-bold text-slate-400 tracking-wider">Unset</span>
                        }
                      </td>
                    </tr>
                  }
                </tbody>
              </table>
            </div>
          </div>
        }
      </div>
    </section>
  `
})
export class RolePermissionManagerComponent {
  private readonly http = inject(BaobabHttpService);
  private readonly shell = inject(ShellStateService);
  private readonly overlay = inject(OverlayManagerService);

  public readonly deskRoute = DESK_ROUTE;
  public readonly appRoute = APP_ROUTE;

  public selectedRole = signal<string>('');
  public filterDocumentType = signal<string>('');

  public permissions = signal<BaobabDocument[]>([]);
  public loading = signal<boolean>(false);

  private readonly cache = inject(SchemaCacheService);
  private readonly systemStatus = toSignal(this.cache.getSystemStatus(), { initialValue: null });

  private rolesSource = signal<string[]>(['System Manager']);
  private documentTypesSource = signal<string[]>([]);

  public loadedRoles = computed(() => this.rolesSource().sort());

  public loadedDocumentTypes = computed(() => {
    const dt = this.documentTypesSource();
    return dt.length > 0 ? dt.sort() : (this.systemStatus()?.loaded_document_types.sort() || []);
  });

  public displayMatrix = computed(() => {
    const role = this.selectedRole();
    if (!role) return [];

    const filterDocumentType = this.filterDocumentType();
    let allDocs = this.loadedDocumentTypes();
    if (filterDocumentType) {
      allDocs = allDocs.filter(d => d === filterDocumentType);
    }

    const perms = this.permissions();
    const idToDocName = this.documentTypeIdToName();
    const map = new Map<string, BaobabDocument>();
    perms.forEach(p => {
      // document_type is stored as UUID in DB — resolve it to the readable name
      let dt = String(p['document_type'] || p['documentType'] || '');
      if (dt && idToDocName.has(dt)) dt = idToDocName.get(dt)!;
      if (dt) map.set(dt, p);
    });

    return allDocs.map(doc => {
      const existing = map.get(doc);
      return existing || { document_type: doc, role: role };
    });
  });

  // UUID → name lookup maps from the options API
  private roleIdToName = signal<Map<string, string>>(new Map());
  private documentTypeIdToName = signal<Map<string, string>>(new Map());
  // name → UUID maps for filtering
  private roleNameToId = signal<Map<string, string>>(new Map());

  constructor() {
    // Fetch roles via getList to get the actual UUIDs
    this.http.getList('Role', { limit: 100 }).subscribe({
      next: (res) => {
        if (res) {
          const idToName = new Map<string, string>();
          const nameToId = new Map<string, string>();
          const names: string[] = [];
          res.forEach((i: any) => {
            const id = String(i.id || '');
            const name = String(i.role_name || i.name || i.id || '');
            if (id) idToName.set(id, name);
            if (name && id) nameToId.set(name, id);
            if (name) names.push(name);
          });
          this.roleIdToName.set(idToName);
          this.roleNameToId.set(nameToId);
          this.rolesSource.set(names.filter(Boolean));
        }
      }
    });

    // Fetch documentTypes: build id→name map
    this.http.getLookupOptions('/api/core/document/Document/options', '', 1000).subscribe(res => {
      if (res.items) {
        const items = res.items as Array<Record<string, unknown>>;
        const idToName = new Map<string, string>();
        const names: string[] = [];
        items.forEach((i: any) => {
          const id = String(i.id || '');
          const name = String(i.name || i.id || '');
          if (id) idToName.set(id, name);
          if (name) names.push(name);
        });
        this.documentTypeIdToName.set(idToName);
        this.documentTypesSource.set(names.filter(Boolean));
      }
    });
  }

  public booleanValue(val: unknown): boolean {
    return val === true || val === 1 || val === '1' || val === 'true';
  }

  public onRoleChange() {
    this.filterDocumentType.set('');
    this.fetchPermissions();
  }

  private fetchPermissions() {
    const roleName = this.selectedRole();
    if (!roleName) {
      this.permissions.set([]);
      return;
    }

    // Resolve role name → UUID for server-side filtering (DB stores UUIDs)
    const roleUuid = this.roleNameToId().get(roleName) ?? roleName;

    this.loading.set(true);
    this.http.getList('RolePermission', { role: roleUuid, limit: 1000 }).subscribe({
      next: (rows) => {
        this.permissions.set(rows);
        this.loading.set(false);
      },
      error: () => {
        this.overlay.showError('Error', 'Failed to load permissions');
        this.loading.set(false);
      }
    });
  }

  public togglePermission(perm: BaobabDocument, field: string, value: boolean) {
    const roleName = this.selectedRole();
    const roleUuid = this.roleNameToId().get(roleName) ?? roleName;

    // document_type on unset rows is already the readable name (we put it there)
    // on existing DB rows it's a UUID — resolve to name for the payload
    const rawDoc = String(perm['document_type'] || perm['documentType'] || '');
    const idToDocName = this.documentTypeIdToName();
    const documentTypeName = idToDocName.has(rawDoc) ? idToDocName.get(rawDoc)! : rawDoc;

    const id = perm['name'] || perm['id'];
    const wasNew = !id;

    if (wasNew) {
      // Send role UUID + documentType name (backend resolves name → UUID via link field resolver)
      const payload = {
        role: roleUuid,
        document_type: documentTypeName,
        has_read: field === 'has_read' ? value : false,
        has_write: field === 'has_write' ? value : false,
        has_create: field === 'has_create' ? value : false,
        has_delete: field === 'has_delete' ? value : false,
        has_access: field === 'has_access' ? value : false,
        can_design: field === 'can_design' ? value : false
      };
      perm[field] = value;
      this.permissions.update(p => [...p, perm]);

      this.http.createDocument('RolePermission', payload).subscribe({
        next: (newPerm) => {
          this.permissions.update(p => [...p.filter(x => x !== perm), newPerm]);
          this.overlay.showSuccess('Created', 'Permission rule attached.');
        },
        error: () => {
          this.permissions.update(p => p.filter(x => x !== perm));
          this.overlay.showError('Error', 'Failed to create rule.');
        }
      });
    } else {
      const prevVal = perm[field] ?? perm[this.snakeToCamel(field)];
      perm[field] = value;
      this.permissions.set([...this.permissions()]);

      this.http.updateDocument('RolePermission', String(id), { [field]: value }).subscribe({
        next: () => this.overlay.showSuccess('Updated', 'Permission rule updated.'),
        error: () => {
          perm[field] = prevVal;
          this.permissions.set([...this.permissions()]);
          this.overlay.showError('Error', 'Failed to update rule.');
        }
      });
    }
  }

  private snakeToCamel(str: string): string {
    return str.replace(/([-_][a-z])/ig, ($1) => {
      return $1.toUpperCase()
        .replace('-', '')
        .replace('_', '');
    });
  }

  public deleteRule(perm: BaobabDocument) {
    const id = perm['name'] || perm['id'];
    if (!id) return;

    this.overlay.confirm('Reset Permissions?', 'Remove all custom rules for this document under this role?').subscribe(res => {
      if (!res) return;
      this.http.deleteDocument('RolePermission', String(id)).subscribe({
        next: () => {
          this.permissions.update(p => p.filter(r => (r['name'] || r['id']) !== id));
          this.overlay.showSuccess('Deleted', 'Rule reset to defaults.');
        },
        error: () => this.overlay.showError('Error', 'Failed to remove rules.')
      });
    });
  }
}
