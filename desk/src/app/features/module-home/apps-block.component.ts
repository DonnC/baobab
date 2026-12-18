import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { catchError, forkJoin, map, of, switchMap } from 'rxjs';
import { BbIcon } from '@baobab/ui-angular';

import { SchemaCacheService } from '../../data-access/cache/schema-cache.service';
import { BaobabResourceDefinition, WorkspaceDocumentSummary } from '../../data-access/models/baobab-api.models';
import { APP_ROUTE, DESK_ROUTE, MODULE_ROUTE } from '../../utils/constants/routes.const';
import { buildModuleDocumentSummaries } from '../../utils/helpers/workspace-catalog.helper';
import { ShellStateService } from '../shell/shell-state.service';

/** The apps a person can open, each with its documents. */
@Component({
  selector: 'app-apps-block',
  imports: [RouterLink, BbIcon],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './apps-block.component.html'
})
export class AppsBlockComponent {
  private readonly cache = inject(SchemaCacheService);
  protected readonly workspace = toSignal(inject(ShellStateService).workspace$, { initialValue: null });
  protected readonly deskRoute = DESK_ROUTE;
  protected readonly moduleRoute = MODULE_ROUTE;
  protected readonly appRoute = APP_ROUTE;
  protected readonly query = signal('');
  protected readonly sections = computed(() => {
    const query = this.query().trim().toLowerCase();
    return (this.workspace()?.appSections ?? [])
      .filter(section => `${section.appLabel} ${section.appId} ${section.description ?? ''}`.toLowerCase().includes(query));
  });

  /** Child tables are left out: they open inside their records. */
  protected readonly documentsByApp = toSignal(
    this.cache.getSystemStatus().pipe(
      switchMap(status => forkJoin(status.loaded_document_types.map(type => this.cache.getSchema(type).pipe(catchError(() => of(null))))).pipe(
        map(schemas => {
          const loaded = schemas.filter((schema): schema is BaobabResourceDefinition => schema !== null);
          const byApp: Partial<Record<string, WorkspaceDocumentSummary[]>> = Object.fromEntries([...new Set(loaded.map(schema => schema.module))].map(appId =>
            [appId, buildModuleDocumentSummaries(appId, loaded, status).filter(document => document.canRead && !document.isChild)]));
          return byApp;
        })
      ))
    ),
    { initialValue: {} as Partial<Record<string, WorkspaceDocumentSummary[]>> }
  );
}
