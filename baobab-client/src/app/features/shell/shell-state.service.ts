import { Injectable, computed, inject, signal } from '@angular/core';
import { Observable, catchError, combineLatest, of, shareReplay, map, switchMap, startWith, Subject } from 'rxjs';

import { RealtimeService } from '../../core/realtime/realtime.service';
import { BaobabHttpService } from '../../data-access/api/baobab-http.service';
import {
  BaobabAppSummary,
  BaobabSystemStatus,
  RequestContext,
  WorkspaceCatalog
} from '../../data-access/models/baobab-api.models';
import { RequestContextService } from '../../core/auth/request-context.service';
import { buildWorkspaceCatalog } from '../../utils/helpers/workspace-catalog.helper';

const EMPTY_STATUS: BaobabSystemStatus = {
  project: 'baobab',
  phase: 'bootstrap',
  mode: 'backend-first-v1',
  capabilities: {
    authoring_mutation: false,
    core_document_authoring: false
  },
  loaded_apps: [],
  loaded_documents: [],
  loaded_doctypes: [],
  security: {
    current_user: {
      actor: 'developer@baobab.local',
      email: 'developer@baobab.local',
      display_name: 'developer@baobab.local',
      enabled: true,
      status: 'Unknown',
      roles: [],
      primary_role: null
    },
    modules: {},
    documents: {}
  }
};

@Injectable({ providedIn: 'root' })
export class ShellStateService {
  private readonly http = inject(BaobabHttpService);
  private readonly requestContext = inject(RequestContextService);
  private readonly realtime = inject(RealtimeService);
  private readonly sidebarState = signal(false);
  private readonly refreshTrigger = new Subject<void>();

  readonly status$: Observable<BaobabSystemStatus> = this.refreshTrigger.pipe(
    startWith(void 0),
    switchMap(() => this.http.getSystemStatus().pipe(catchError(() => of(EMPTY_STATUS)))),
    shareReplay(1)
  );

  readonly apps$: Observable<BaobabAppSummary[]> = this.refreshTrigger.pipe(
    startWith(void 0),
    switchMap(() => this.http.getApps().pipe(catchError(() => of([])))),
    shareReplay(1)
  );

  readonly workspace$: Observable<WorkspaceCatalog> = combineLatest({
    status: this.status$,
    apps: this.apps$
  }).pipe(map(({ status, apps }) => buildWorkspaceCatalog(status, apps)), shareReplay(1));

  readonly context = this.requestContext.context;
  readonly sidebarCollapsed = computed(() => this.sidebarState());
  readonly notifications$ = this.realtime.notifications$;
  readonly realtimeConnection$ = this.realtime.connection$;

  connectRealtime(): void {
    this.realtime.connect();
  }

  refreshWorkspace(): void {
    this.refreshTrigger.next();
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
