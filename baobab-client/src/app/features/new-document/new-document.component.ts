import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { finalize } from 'rxjs';

import { BaobabHttpService } from '../../data-access/api/baobab-http.service';
import { ShellStateService } from '../shell/shell-state.service';
import { OverlayManagerService } from '../../shared/ui/dialog/overlay-manager.service';
import {
  APP_ROUTE,
  DESK_ROUTE,
  DEV_MODE_QUERY_PARAM,
  DEV_MODE_VALUE,
  MODULE_ROUTE
} from '../../utils/constants/routes.const';
import { LucideAngularModule } from 'lucide-angular';
import { AsyncPipe } from '@angular/common';

@Component({
  selector: 'app-new-document',
  imports: [ReactiveFormsModule, LucideAngularModule, AsyncPipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <section class="mx-auto max-w-2xl px-7 py-16">
      <div class="rounded-2xl border border-slate-200 bg-white p-8 shadow-sm">
        <h1 class="text-2xl font-bold tracking-tight text-slate-900">Create New Baobab Document</h1>
        <p class="mt-2 text-sm text-slate-500">
          Initialize a new schema definition. After creating it, you will be redirected to the Vant-Flow builder to design its properties and fields.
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

          <div class="flex items-center justify-end gap-3 pt-4 border-t border-slate-100">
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
                <lucide-icon name="loader" class="w-4 h-4 animate-spin"></lucide-icon>
              } @else {
                <lucide-icon name="plus" class="w-4 h-4"></lucide-icon>
              }
              Create Document
            </button>
          </div>
        </form>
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
  }

  submit(): void {
    if (this.form.invalid) return;

    this.loading.set(true);
    const payload = this.form.value;

    this.http
      .saveDocument('Document', null, payload as Record<string, unknown>)
      .pipe(finalize(() => this.loading.set(false)))
      .subscribe({
        next: (document) => {
          this.overlay.showSuccess('Document Created', (payload.resource_label ?? 'Document') + ' was initialized successfully.');
          // Navigate to Dev Mode Builder for this schema record.
          this.router.navigate(['/', DESK_ROUTE, APP_ROUTE, 'Document', document['name']], {
            queryParams: { [DEV_MODE_QUERY_PARAM]: DEV_MODE_VALUE }
          });
        },
        error: () => this.overlay.showError('Creation Failed', 'Failed to initialize Document schema in Baobab.')
      });
  }

  cancel(): void {
    const mod = this.form.value.module;
    if (mod) {
      this.router.navigate(['/', DESK_ROUTE, MODULE_ROUTE, mod]);
    } else {
      this.router.navigate(['/', DESK_ROUTE, DEV_MODE_VALUE]);
    }
  }
}
