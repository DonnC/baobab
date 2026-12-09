import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { finalize, map, switchMap } from 'rxjs';
import { VfBuilder, VfCustomizeConfig, VfFormCustomization } from 'vant-flow';

import { BaobabHttpService } from '../../data-access/api/baobab-http.service';
import { SchemaCacheService } from '../../data-access/cache/schema-cache.service';
import { BaobabCustomizationView } from '../../data-access/models/baobab-api.models';
import { IconComponent } from '../../shared/ui/icon/icon.component';
import { APP_ROUTE, DESK_ROUTE } from '../../utils/constants/routes.const';

/**
 * Adds an app's fields to a document that Baobab or another app owns. The original form and other apps' fields
 * stay locked; only the chosen app's customization changes, and it is saved as files in that app.
 */
@Component({
  selector: 'app-customize-form',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [VfBuilder, IconComponent, RouterLink],
  template: `
    <div class="flex h-full min-h-0 flex-col">
      <div class="flex h-11 shrink-0 items-center gap-2 border-b border-border bg-card px-4">
        <a [routerLink]="backLink()" title="Back to the list" aria-label="Back to the list"
          class="flex h-8 w-8 items-center justify-center rounded text-muted-foreground hover:bg-accent hover:text-foreground">
          <app-icon name="chevron-left" [size]="16" />
        </a>
        <span class="text-sm font-semibold text-foreground">{{ documentType() }}</span>
        <span class="flex-1"></span>
        @if (editableApps().length > 1) {
          <select class="h-8 rounded border border-border bg-card px-2 text-xs" title="App that keeps these fields"
            aria-label="App that keeps these fields" [value]="appId()" (change)="chooseApp($any($event.target).value)">
            @for (app of editableApps(); track app.app_id) { <option [value]="app.app_id">{{ app.label }}</option> }
          </select>
        }
        <button type="button" title="Save customization" aria-label="Save customization" data-testid="save-customization"
          [disabled]="!draft() || saving()" (click)="save()"
          class="flex h-8 items-center gap-1.5 rounded bg-primary px-3 text-xs font-semibold text-primary-foreground disabled:opacity-40">
          <app-icon [name]="saving() ? 'loader' : 'save'" [size]="14" />
          Save
        </button>
      </div>

      @if (error()) {
        <div role="alert" class="border-b border-destructive/30 bg-destructive/10 px-4 py-2 text-xs text-destructive">{{ error() }}</div>
      }

      <div class="min-h-0 flex-1">
        @if (view(); as loaded) {
          @if (config(); as active) {
            <vf-builder class="block h-full" [initialSchema]="loaded.vant_schema" [customize]="active"
              [customization]="saved()" [showScriptEditor]="false"
              (customizationChange)="draft.set($event)" (exitCustomize)="exit()"></vf-builder>
          } @else {
            <div class="flex h-full flex-col items-center justify-center gap-2 text-sm text-muted-foreground" data-testid="no-customizing-app">
              <app-icon name="lock" [size]="20" />
              No app in this workspace can customize {{ documentType() }}.
            </div>
          }
        }
      </div>
    </div>
  `
})
export class CustomizeFormComponent {
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly http = inject(BaobabHttpService);
  private readonly cache = inject(SchemaCacheService);

  protected readonly documentType = signal('');
  protected readonly view = signal<BaobabCustomizationView | null>(null);
  protected readonly appId = signal<string | null>(null);
  protected readonly draft = signal<VfFormCustomization | null>(null);
  protected readonly saving = signal(false);
  protected readonly error = signal<string | null>(null);

  protected readonly editableApps = computed(() => this.view()?.apps.filter(app => app.editable) ?? []);
  protected readonly backLink = computed(() => ['/', DESK_ROUTE, APP_ROUTE, this.documentType()]);

  /** The chosen app's saved customization; its field names can no longer change. */
  protected readonly saved = computed<VfFormCustomization | null>(() =>
    this.view()?.customizations.find(entry => entry.owner === this.appId()) ?? null);

  protected readonly config = computed<VfCustomizeConfig | null>(() => {
    const view = this.view();
    const app = this.editableApps().find(candidate => candidate.app_id === this.appId());
    if (!view || !app) {
      return null;
    }
    return {
      owner: app.app_id,
      label: app.label,
      fieldnamePrefix: `custom_${app.app_id}_`,
      title: view.document_type,
      customizations: view.customizations
    };
  });

  constructor() {
    this.route.paramMap.pipe(
      map(params => params.get('documentType') ?? ''),
      switchMap(documentType => {
        this.documentType.set(documentType);
        this.view.set(null);
        return this.http.getCustomizations(documentType);
      }),
      takeUntilDestroyed()
    ).subscribe({
      next: view => {
        this.view.set(view);
        this.appId.set(view.apps.find(app => app.editable)?.app_id ?? null);
      },
      error: () => this.error.set(`${this.documentType()} cannot be customized here.`)
    });
  }

  protected chooseApp(appId: string): void {
    this.draft.set(null);
    this.appId.set(appId);
  }

  protected save(): void {
    const draft = this.draft();
    const appId = this.appId();
    const view = this.view();
    if (!draft || !appId || !view) {
      return;
    }
    this.saving.set(true);
    this.error.set(null);
    this.http.saveCustomization(view.document_type, appId, draft)
      .pipe(finalize(() => this.saving.set(false)))
      .subscribe({
        next: saved => {
          const others = view.customizations.filter(entry => entry.owner !== appId);
          const position = view.customizations.findIndex(entry => entry.owner === appId);
          const customizations = position < 0
            ? [...others, saved]
            : view.customizations.map(entry => (entry.owner === appId ? saved : entry));
          this.view.set({ ...view, customizations });
          this.draft.set(null);
          this.cache.invalidate(view.document_type);
        },
        error: failure => this.error.set(failure?.error?.message ?? failure?.error?.detail ?? 'The customization was not saved.')
      });
  }

  protected exit(): void {
    void this.router.navigate(this.backLink());
  }
}
