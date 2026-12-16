import { AsyncPipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { AbstractControl, FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { ActivatedRoute, Router } from '@angular/router';
import { filter, finalize, take } from 'rxjs';

import { BaobabHttpService } from '../../data-access/api/baobab-http.service';
import { BaobabDocumentAuthoringRequest } from '../../data-access/models/baobab-api.models';
import { ShellStateService } from '../shell/shell-state.service';
import { OverlayManagerService } from '../../shared/ui/dialog/overlay-manager.service';
import {
  APP_ROUTE,
  DESK_ROUTE,
  DEV_MODE_QUERY_PARAM,
  DEV_MODE_VALUE,
  DEV_ROUTE,
  MODULE_ROUTE
} from '../../utils/constants/routes.const';
import { extractBaobabContract } from '../../utils/helpers/schema-flattener';
import { DocumentDefinition } from 'vant-flow';
import { namingFields, namingProblem, renameNamingFields, toFieldname } from '../../utils/helpers/naming-rule.helper';
import { NamingRuleComponent } from '../../shared/ui/naming-rule/naming-rule.component';
import { IconComponent } from '../../shared/ui/icon/icon.component';

@Component({
  selector: 'app-new-document',
  imports: [ReactiveFormsModule, AsyncPipe, IconComponent, NamingRuleComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <section class="flex-1 overflow-y-auto bg-background">
      <div class="mx-auto max-w-4xl px-8 py-10">
        <div class="mb-8">
          <span class="text-[11px] font-semibold uppercase tracking-widest text-muted-foreground opacity-70">Developer</span>
          <h1 class="mt-1 text-2xl font-semibold tracking-tight text-foreground">Create New Document</h1>
          <p class="mt-1.5 max-w-xl text-sm text-muted-foreground">
            Initialize a new schema definition. After creating it, you will be redirected to the builder.
          </p>
        </div>

      <div class="max-w-2xl rounded-xl border border-border bg-card p-6">
          <form [formGroup]="form" (ngSubmit)="submit()" class="space-y-6">
            <div>
              <label class="mb-1.5 block text-xs font-semibold text-foreground">Document Label (Name)</label>
              <p class="mb-2 text-[11px] text-muted-foreground">Human-readable name. Used as the document type identifier.</p>
              <input
                type="text"
                formControlName="resource_label"
                class="w-full rounded-lg border border-border bg-background px-3 py-2.5 text-sm outline-hidden transition focus:border-brand focus:ring-2 focus:ring-brand"
                placeholder="e.g. Sales Invoice"
                autocomplete="off" />
            </div>

            <div>
              <label class="mb-1.5 block text-xs font-semibold text-foreground">Module Context</label>
              <p class="mb-2 text-[11px] text-muted-foreground">Which module this document belongs to.</p>
              <div class="relative">
                <select formControlName="module"
                  class="w-full appearance-none rounded-lg border border-border bg-background px-3 py-2.5 text-sm outline-hidden transition focus:border-brand focus:ring-2 focus:ring-brand">
                  @for (app of apps$ | async; track app.appId) {
                    <option [value]="app.appId">{{ app.appLabel }}</option>
                  }
                </select>
                <app-icon name="chevron-down" [size]="16"
                  class="pointer-events-none absolute right-3 top-1/2 -translate-y-1/2 text-muted-foreground"></app-icon>
              </div>
            </div>

            <div>
              <span class="mb-1.5 block text-xs font-semibold text-foreground">Record names</span>
              <p class="mb-2 text-[11px] text-muted-foreground">What each new record is called.</p>
              <app-naming-rule [value]="form.controls.autoname.value ?? ''" (valueChange)="form.controls.autoname.setValue($event)" />
            </div>

            <div class="grid gap-3 sm:grid-cols-2">
              <label class="flex items-center justify-between gap-3 rounded-lg border border-border bg-background px-4 py-3">
                <span>
                  <span class="block text-xs font-semibold text-foreground">Track changes</span>
                  <span class="mt-0.5 block text-[11px] text-muted-foreground">Capture document diffs in Version activity.</span>
                </span>
                <input type="checkbox" class="h-4 w-4 rounded-md border-border accent-emerald-600" formControlName="track_changes">
              </label>

              <label class="flex items-center justify-between gap-3 rounded-lg border border-border bg-background px-4 py-3">
                <span>
                  <span class="block text-xs font-semibold text-foreground">Track views</span>
                  <span class="mt-0.5 block text-[11px] text-muted-foreground">Record who opens each record, for Activity and timelines.</span>
                </span>
                <input type="checkbox" class="h-4 w-4 rounded-md border-border accent-emerald-600" formControlName="track_views">
              </label>

              <label class="flex items-center justify-between gap-3 rounded-lg border border-border bg-background px-4 py-3">
                <span>
                  <span class="block text-xs font-semibold text-foreground">Is Child Table</span>
                  <span class="mt-0.5 block text-[11px] text-muted-foreground">Use this only for child document rows selected by ChildTable fields.</span>
                </span>
                <input type="checkbox" class="h-4 w-4 rounded-md border-border accent-emerald-600" formControlName="is_child_table">
              </label>

              <label class="flex items-center justify-between gap-3 rounded-lg border border-border bg-background px-4 py-3">
                <span>
                  <span class="block text-xs font-semibold text-foreground">Readonly After Save</span>
                  <span class="mt-0.5 block text-[11px] text-muted-foreground">Open saved records in readonly mode by default.</span>
                </span>
                <input type="checkbox" class="h-4 w-4 rounded-md border-border accent-emerald-600" formControlName="readonly_after_save">
              </label>

              <label class="flex items-center justify-between gap-3 rounded-lg border border-border bg-background px-4 py-3">
                <span>
                  <span class="block text-xs font-semibold text-foreground">User Cannot Create</span>
                  <span class="mt-0.5 block text-[11px] text-muted-foreground">Hide create actions for this Document in Desk.</span>
                </span>
                <input type="checkbox" class="h-4 w-4 rounded-md border-border accent-emerald-600" formControlName="user_cannot_create">
              </label>

              <label class="flex items-center justify-between gap-3 rounded-lg border border-border bg-background px-4 py-3">
                <span>
                  <span class="block text-xs font-semibold text-foreground">Single</span>
                  <span class="mt-0.5 block text-[11px] text-muted-foreground">One record per workspace, such as settings.</span>
                </span>
                <input type="checkbox" class="h-4 w-4 rounded-md border-border accent-emerald-600" formControlName="single">
              </label>
            </div>

            <div class="flex items-center justify-end gap-3 pt-1">
              <button
                type="button"
                (click)="cancel()"
                class="rounded-lg px-4 py-2 text-sm font-medium text-muted-foreground transition-colors hover:bg-accent hover:text-foreground">
                Cancel
              </button>
              <button
                type="submit"
                [disabled]="form.invalid || loading()"
                class="flex items-center gap-2 rounded-lg bg-brand px-5 py-2 text-sm font-semibold text-brand-foreground transition-all hover:opacity-90 disabled:cursor-not-allowed disabled:bg-muted disabled:text-muted-foreground">
                @if (loading()) {
                  <span class="inline-flex animate-spin"><app-icon name="settings" [size]="16"></app-icon></span>
                } @else {
                  <app-icon name="file-text" [size]="16"></app-icon>
                }
                Create Document
              </button>
            </div>
          </form>
      </div>
      </div>
    </section>
  `
})
export class NewDocumentComponent {
  private readonly fb = inject(FormBuilder);
  private readonly http = inject(BaobabHttpService);
  private readonly router = inject(Router);
  private readonly route = inject(ActivatedRoute);
  private readonly shellState = inject(ShellStateService);
  private readonly overlay = inject(OverlayManagerService);

  readonly apps$ = this.shellState.apps$;
  readonly loading = signal(false);

  readonly form = this.fb.group({
    resource_label: ['', Validators.required],
    module: ['', Validators.required],
    autoname: ['', (control: AbstractControl) => namingProblem(control.value ?? '') ? { naming: true } : null],
    track_changes: [false],
    track_views: [false],
    is_child_table: [false],
    readonly_after_save: [true],
    user_cannot_create: [false],
    single: [false]
  });

  constructor() {
    const defaultModule = this.route.snapshot.queryParamMap.get('module');
    if (defaultModule) {
      this.form.patchValue({ module: defaultModule });
    }
    this.apps$.pipe(filter(apps => apps.length > 0), take(1)).subscribe(apps => {
      if (!this.form.value.module) {
        this.form.patchValue({ module: apps[0].appId });
      }
    });
  }

  submit(): void {
    if (this.form.invalid) return;

    const resourceLabel = String(this.form.value.resource_label ?? '').trim();
    const moduleId = String(this.form.value.module ?? '').trim();
    const autoname = renameNamingFields(String(this.form.value.autoname ?? '').trim(), toFieldname);
    const trackChanges = Boolean(this.form.value.track_changes);
    const trackViews = Boolean(this.form.value.track_views);
    const isChild = Boolean(this.form.value.is_child_table);
    const readonlyAfterSave = Boolean(this.form.value.readonly_after_save);
    const userCannotCreate = Boolean(this.form.value.user_cannot_create);
    const single = Boolean(this.form.value.single) && !isChild;
    const documentType = this.toDocumentType(resourceLabel);
    const schema = this.buildInitialSchema(
      documentType,
      resourceLabel,
      moduleId,
      autoname,
      trackChanges,
      isChild,
      readonlyAfterSave,
      userCannotCreate,
      single,
      trackViews
    );
    const request: BaobabDocumentAuthoringRequest = {
      vant_schema: schema,
      extracted_schema: extractBaobabContract(schema),
      client_script: null
    };

    this.loading.set(true);
    this.http
      .saveAuthoring(documentType, request)
      .pipe(finalize(() => this.loading.set(false)))
      .subscribe({
        next: () => {
          this.shellState.refreshWorkspace();
          this.overlay.showSuccess('Document Created', `${resourceLabel || documentType} was initialized successfully.`);
          this.router.navigate(['/', DESK_ROUTE, APP_ROUTE, documentType, 'new'], {
            queryParams: { [DEV_MODE_QUERY_PARAM]: DEV_MODE_VALUE }
          });
        },
        error: () => undefined
      });
  }

  cancel(): void {
    const mod = this.form.value.module;
    if (mod) {
      this.router.navigate(['/', DESK_ROUTE, MODULE_ROUTE, mod]);
    } else {
      this.router.navigate(['/', DESK_ROUTE, DEV_ROUTE]);
    }
  }

  /**
   * "Stock transfer" → StockTransfer. Capitals inside a word stay as typed ("RegBranch" → RegBranch);
   * a word in capitals is read as a word ("HR policy" → HrPolicy).
   */
  private toDocumentType(label: string): string {
    const cleaned = label
      .replace(/[^A-Za-z0-9 ]+/g, ' ')
      .trim()
      .split(/\s+/)
      .filter(Boolean)
      .map(token => token === token.toUpperCase()
        ? token.charAt(0) + token.slice(1).toLowerCase()
        : token.charAt(0).toUpperCase() + token.slice(1))
      .join('');

    return cleaned || 'NewDocument';
  }

  /** Records cannot be named from a field that is not there, so the document starts with it. */
  private fieldsForNames(autoname: string): Record<string, unknown>[] {
    return [...new Set(namingFields(autoname))].map(fieldname => ({
      id: fieldname,
      fieldname,
      label: fieldname.split('_').map(word => word.charAt(0).toUpperCase() + word.slice(1)).join(' '),
      fieldtype: 'Data',
      mandatory: true
    }));
  }

  private buildInitialSchema(
    documentType: string,
    resourceLabel: string,
    moduleId: string,
    autoname: string,
    trackChanges: boolean,
    isChild: boolean,
    readonlyAfterSave: boolean,
    userCannotCreate: boolean,
    single = false,
    trackViews = false
  ): DocumentDefinition {
    const schema = {
      name: documentType,
      module: moduleId,
      description: resourceLabel,
      is_child_table: isChild,
      autoname: autoname || null,
      track_changes: trackChanges,
      readonly_after_save: readonlyAfterSave,
      user_cannot_create: userCannotCreate,
      metadata: {
        resource_type: 'document',
        tenant_scoped: true,
        autoname: autoname || null,
        track_changes: trackChanges,
        is_child_table: isChild,
        readonly_after_save: readonlyAfterSave,
        user_cannot_create: userCannotCreate,
        ...(trackViews ? { track_views: true } : {}),
        ...(single ? { single: true } : {})
      },
      sections: [
        {
          id: 'main-section',
          label: 'Main',
          description: 'Start adding fields for this Document.',
          columns_count: 2,
          columns: [
            { id: 'left-column', fields: this.fieldsForNames(autoname) },
            { id: 'right-column', fields: [] }
          ]
        }
      ],
      actions: {
        submit: {
          label: 'Save',
          visible: true,
          type: 'primary'
        }
      }
    } as unknown as DocumentDefinition & Record<string, unknown>;

    return schema;
  }
}
