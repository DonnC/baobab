import { Injectable, computed, inject, signal } from '@angular/core';
import { Observable, catchError, combineLatest, forkJoin, of, shareReplay, switchMap, map } from 'rxjs';

import { RealtimeService } from '../../core/realtime/realtime.service';
import { BaobabHttpService } from '../../data-access/api/baobab-http.service';
import {
  BaobabAppSummary,
  BaobabSystemStatus,
  RequestContext,
  WorkspaceCatalog
} from '../../data-access/models/baobab-api.models';
import { RequestContextService } from '../../core/auth/request-context.service';
import { SchemaCacheService } from '../../data-access/cache/schema-cache.service';
import { buildWorkspaceCatalog } from '../../utils/helpers/workspace-catalog.helper';

const EMPTY_STATUS: BaobabSystemStatus = {
  project: 'baobab',
  phase: 'bootstrap',
  mode: 'backend-first-v1',
  loaded_apps: [],
  loaded_documents: [],
  loaded_doctypes: []
};

@Injectable({ providedIn: 'root' })
export class ShellStateService {
  private readonly http = inject(BaobabHttpService);
  private readonly cache = inject(SchemaCacheService);
  private readonly requestContext = inject(RequestContextService);
  private readonly realtime = inject(RealtimeService);
  private readonly sidebarState = signal(false);

  readonly status$: Observable<BaobabSystemStatus> = this.http
    .getSystemStatus()
    .pipe(catchError(() => of(EMPTY_STATUS)), shareReplay(1));

  readonly apps$: Observable<BaobabAppSummary[]> = this.http
    .getApps()
    .pipe(catchError(() => of([])), shareReplay(1));

  readonly workspace$: Observable<WorkspaceCatalog> = combineLatest({
    status: this.status$,
    apps: this.apps$
  }).pipe(
    switchMap(({ status, apps }) => {
      if (status.loaded_doctypes.length === 0) {
        return of(buildWorkspaceCatalog(status, apps, []));
      }

      return forkJoin(
        status.loaded_doctypes.map(doctype =>
          this.cache.getSchema(doctype).pipe(catchError(() => of(null)))
        )
      ).pipe(
        map(schemas =>
          buildWorkspaceCatalog(
            status,
            apps,
            schemas.filter(schema => schema !== null)
          )
        )
      );
    }),
    shareReplay(1)
  );

  readonly context = this.requestContext.context;
  readonly sidebarCollapsed = computed(() => this.sidebarState());
  readonly notifications$ = this.realtime.notifications$;
  readonly realtimeConnection$ = this.realtime.connection$;

  connectRealtime(): void {
    this.realtime.connect();
  }

  toggleSidebar(): void {
    this.sidebarState.update(current => !current);
  }

  dismissNotification(createdAt: string): void {
    this.realtime.dismiss(createdAt);
  }

  updateContext(patch: Partial<RequestContext>): void {
    this.requestContext.updateContext(patch);
  }
}
