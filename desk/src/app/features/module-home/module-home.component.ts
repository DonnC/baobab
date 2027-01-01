import { ChangeDetectionStrategy, Component, computed, inject, signal, viewChild } from '@angular/core';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { NgTemplateOutlet } from '@angular/common';
import { toObservable, toSignal } from '@angular/core/rxjs-interop';
import { catchError, combineLatest, forkJoin, map, of, switchMap } from 'rxjs';
import { BbIcon, BbOverlay } from '@baobab/ui-angular';

import { BaobabHttpService } from '../../data-access/api/baobab-http.service';
import { SchemaCacheService } from '../../data-access/cache/schema-cache.service';
import {
  APP_ROUTE,
  DESK_ROUTE,
  DEV_MODE_QUERY_PARAM,
  DEV_MODE_VALUE,
  MODULE_ROUTE
} from '../../utils/constants/routes.const';
import { AppHomeComponent } from './app-home.component';
import { ModuleHomeFacade } from './module-home.facade';

@Component({
  selector: 'app-module-home',
  imports: [AppHomeComponent, RouterLink, BbIcon, NgTemplateOutlet],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './module-home.component.html'
})
export class ModuleHomeComponent {
  private readonly route = inject(ActivatedRoute);
  private readonly facade = inject(ModuleHomeFacade);
  private readonly http = inject(BaobabHttpService);
  private readonly cache = inject(SchemaCacheService);
  private readonly overlay = inject(BbOverlay);
  private readonly refreshTick = signal(0);

  protected readonly vm = toSignal(
    combineLatest([
      this.route.paramMap,
      toObservable(this.refreshTick)
    ]).pipe(
      map(([params]) => params.get('appId') ?? ''),
      switchMap(appId => this.facade.load(appId))
    ),
    { initialValue: null }
  );

  /** The module's web pages and portals; empty when it has none or the list cannot be read. */
  protected readonly pages = toSignal(
    this.route.paramMap.pipe(
      map(params => params.get('appId') ?? ''),
      switchMap(appId => this.cache.getAppPages(appId).pipe(catchError(() => of({ web_pages: [], portals: [] }))))
    ),
    { initialValue: { web_pages: [], portals: [] } }
  );
  protected readonly mainDocuments = computed(() => (this.vm()?.documents ?? []).filter(document => !document.isChild));
  protected readonly childDocuments = computed(() => (this.vm()?.documents ?? []).filter(document => document.isChild));
  protected readonly builderQuery = { [DEV_MODE_QUERY_PARAM]: DEV_MODE_VALUE };

  protected readonly deskRoute = DESK_ROUTE;
  protected readonly appRoute = APP_ROUTE;
  protected readonly moduleRoute = MODULE_ROUTE;
  protected readonly pageTitle = computed(() => this.vm()?.appLabel ?? 'Module');
  /** The app's documents have an address of their own, so its home stays as it was designed. */
  protected readonly documentsView = toSignal(this.route.queryParamMap.pipe(map(params => params.get('view') === 'documents')), { initialValue: false });
  private readonly home = viewChild(AppHomeComponent);
  /** An app without a home shows its documents. */
  protected readonly showDocuments = computed(() => {
    const home = this.home();
    return !!home?.settled() && !home.editing() && (this.documentsView() || !home.filled());
  });
  private readonly countedDocuments = computed(() => this.showDocuments() ? this.vm() : null);
  /** Records in each document type the user can read, counted only once the documents view shows; absent until counted, null when it cannot be. */
  protected readonly counts = toSignal(
    toObservable(this.countedDocuments).pipe(
      switchMap(vm => {
        const readable = (vm?.documents ?? []).filter(document => document.canRead && !document.isChild);
        if (!readable.length) {
          return of({} as Record<string, number | null>);
        }
        return forkJoin(readable.map(document =>
          this.http.getListResult(document.documentType, { limit: 1, offset: 0, fields: ['name'] }).pipe(
            map(result => [document.documentType, result.total] as const),
            catchError(() => of([document.documentType, null] as const))
          )
        )).pipe(map(entries => Object.fromEntries(entries) as Record<string, number | null>));
      })
    ),
    { initialValue: {} as Record<string, number | null> }
  );
  protected readonly currentAppId = toSignal(
    this.route.paramMap.pipe(map(p => p.get('appId') ?? '')),
    { initialValue: '' }
  );

  protected countLabel(documentType: string): string {
    const count = this.counts()[documentType];
    return typeof count === 'number' ? count.toLocaleString() : '';
  }

  protected deleteDocumentDefinition(documentType: string, label: string): void {
    this.overlay.confirm(
      `Delete the ${label} document type? This only works when it has no saved records and no other document links to it.`,
      'Delete document type'
    ).subscribe(confirmed => {
      if (!confirmed) {
        return;
      }

      this.http.deleteDocumentDefinition(documentType).subscribe({
        next: () => {
          this.cache.invalidate(documentType);
          this.overlay.showSuccess('Document type deleted', `${label} was removed.`);
          this.refreshTick.update(value => value + 1);
        }
      });
    });
  }
}
