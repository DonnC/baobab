import { AsyncPipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { ActivatedRoute, Router } from '@angular/router';
import { finalize, take } from 'rxjs';

import { BaobabHttpService } from '../../data-access/api/baobab-http.service';
import { BaobabDocTypeAuthoringRequest } from '../../data-access/models/baobab-api.models';
import { IconComponent } from '../../shared/ui/icon/icon.component';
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

@Component({
  selector: 'app-new-document',
  imports: [ReactiveFormsModule, AsyncPipe, IconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <section class="mx-auto max-w-[84rem] px-7 py-10">
      <div class="grid gap-8 xl:grid-cols-[minmax(0,44rem)_minmax(18rem,1fr)]">
        <div class="rounded-[1.35rem] border border-[#d7e1f1] bg-white p-8">
          <p class="text-xs font-semibold uppercase tracking-[0.24em] text-[#8fa2c2]">Developer</p>
          <h1 class="mt-3 text-[2.1rem] font-semibold tracking-tight text-[#091b44]">Create New Baobab Document</h1>
          <p class="mt-2 text-sm leading-7 text-[#647aa3]">
            Initialize a new schema definition. After creating it, you will be redirected to the Vant builder to design fields, layout, list-view behavior, and client scripts.
          </p>

          <form [formGroup]="form" (ngSubmit)="submit()" class="mt-8 space-y-6">
            <div>
              <label class="ui-label block text-sm font-medium text-slate-700">Document Label (Name)</label>
              <input
                type="text"
                formControlName="resource_label"
                class="ui-input mt-1"
                placeholder="e.g. Sales Invoice"
                autocomplete="off" />
            </div>

            <div>
              <label class="ui-label block text-sm font-medium text-slate-700">Module Context</label>
              <select formControlName="module" class="ui-select mt-1 bg-slate-50">
                @for (app of apps$ | async; track app.appId) {
                  <option [value]="app.appId">{{ app.appLabel }}</option>
                }
              </select>
            </div>

            <div class="rounded-[1rem] border border-[#d7e1f1] bg-[#f7faff] px-4 py-4 text-sm leading-7 text-[#647aa3]">
              Baobab will create the new Document definition by saving an initial authoring schema, then register it into runtime metadata so it becomes available immediately in the desk.
            </div>

            <div class="flex items-center justify-end gap-3 border-t border-slate-100 pt-4">
              <button
                type="button"
                (click)="cancel()"
                class="ui-btn-ghost text-slate-600">
                Cancel
              </button>
              <button
                type="submit"
                [disabled]="form.invalid || loading()"
                class="ui-btn-primary flex items-center gap-2 px-6">
                @if (loading()) {
                  <span class="inline-flex animate-spin"><app-icon name="settings" [size]="16"></app-icon></span>
                } @else {
                  <app-icon name="plus" [size]="16"></app-icon>
                }
                Create Document
              </button>
            </div>
          </form>
        </div>

        <aside class="space-y-6">
          <section class="rounded-[1.35rem] border border-[#d7e1f1] bg-white p-6">
            <p class="text-xs font-semibold uppercase tracking-[0.24em] text-[#8fa2c2]">Creation Flow</p>
            <ol class="mt-4 space-y-4 text-sm leading-7 text-[#647aa3]">
              <li>1. Name the new Document and choose its module.</li>
              <li>2. Baobab registers an initial runtime definition for the new Document.</li>
              <li>3. The desk opens builder mode so you can continue authoring immediately.</li>
            </ol>
          </section>
        </aside>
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
    module: ['', Validators.required]
  });

  constructor() {
    const defaultModule = this.route.snapshot.queryParamMap.get('module');
    if (defaultModule) {
      this.form.patchValue({ module: defaultModule });
    }
    this.apps$.pipe(take(1)).subscribe(apps => {
      if (!this.form.value.module && apps.length > 0) {
        this.form.patchValue({ module: apps[0].appId });
      }
    });
  }

  submit(): void {
    if (this.form.invalid) return;

    const resourceLabel = String(this.form.value.resource_label ?? '').trim();
    const moduleId = String(this.form.value.module ?? '').trim();
    const documentType = this.toDocumentType(resourceLabel);
    const schema = this.buildInitialSchema(documentType, resourceLabel, moduleId);
    const request: BaobabDocTypeAuthoringRequest = {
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

  private toDocumentType(label: string): string {
    const cleaned = label
      .replace(/[^A-Za-z0-9 ]+/g, ' ')
      .trim()
      .split(/\s+/)
      .filter(Boolean)
      .map(token => token.charAt(0).toUpperCase() + token.slice(1).toLowerCase())
      .join('');

    return cleaned || 'NewDocument';
  }

  private buildInitialSchema(
    documentType: string,
    resourceLabel: string,
    moduleId: string
  ): DocumentDefinition {
    return {
      name: documentType,
      module: moduleId,
      description: resourceLabel,
      sections: [
        {
          id: 'main-section',
          label: 'Main',
          description: 'Start adding fields for this Document.',
          columns_count: 2,
          columns: [
            { id: 'left-column', fields: [] },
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
    };
  }
}
