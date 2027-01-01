import { Injectable, computed, inject, signal } from '@angular/core';
import { toObservable, toSignal } from '@angular/core/rxjs-interop';
import { BreakpointObserver } from '@angular/cdk/layout';
import { Observable, catchError, combineLatest, of, shareReplay, map, switchMap, startWith, Subject } from 'rxjs';

import { RealtimeService } from '../../core/realtime/realtime.service';
import { SchemaCacheService } from '../../data-access/cache/schema-cache.service';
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
  loaded_document_types: [],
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
  private readonly cache = inject(SchemaCacheService);
  private readonly requestContext = inject(RequestContextService);
  private readonly realtime = inject(RealtimeService);
  private readonly narrow = toSignal(inject(BreakpointObserver).observe('(max-width: 767px)').pipe(map(value => value.matches)), { initialValue: false });
  private readonly sidebarState = signal<boolean | null>(null);
  private readonly refreshTrigger = new Subject<void>();
  private readonly changes$ = combineLatest([toObservable(this.requestContext.context), this.refreshTrigger.pipe(startWith(void 0))]);

  readonly status$: Observable<BaobabSystemStatus> = this.changes$.pipe(
    // The first read is shared with screens that ask the cache; a refresh or a new context reads afresh.
    switchMap((_, index) => (index === 0 ? this.cache.getSystemStatus() : this.cache.reloadSystemStatus()).pipe(catchError(() => of(EMPTY_STATUS)), startWith(EMPTY_STATUS))),
    shareReplay(1)
  );

  /** The latest status, for code that must answer at once (such as whether a Link picker offers "Create a new …"). */
  readonly status = toSignal(this.status$, { initialValue: EMPTY_STATUS });

  readonly apps$: Observable<BaobabAppSummary[]> = this.changes$.pipe(
    switchMap((_, index) => (index === 0 ? this.cache.getApps() : this.cache.reloadApps()).pipe(catchError(() => of([])), startWith([]))),
    shareReplay(1)
  );

  readonly workspace$: Observable<WorkspaceCatalog> = combineLatest({
    status: this.status$,
    apps: this.apps$
  }).pipe(map(({ status, apps }) => buildWorkspaceCatalog(status, apps)), shareReplay(1));

  private readonly appLabels = toSignal(
    this.apps$.pipe(map(apps => new Map(apps.map(app => [app.appId, app.appLabel] as const)))),
    { initialValue: new Map<string, string>() }
  );

  /** The label people know a module by: its app's label, never the raw id ("asset-register"). */
  moduleLabel(module: string | null | undefined): string {
    if (!module) {
      return '';
    }
    if (module === 'core') {
      return 'Core';
    }
    return this.appLabels().get(module) ?? module.replace(/[-_]+/g, ' ').replace(/\b\w/g, letter => letter.toUpperCase());
  }

  readonly context = this.requestContext.context;
  readonly sidebarCollapsed = computed(() => this.sidebarState() ?? this.narrow());
  readonly realtimeConnection$ = this.realtime.connection$;

  connectRealtime(): void {
    this.realtime.connect();
  }

  refreshWorkspace(): void {
    this.refreshTrigger.next();
  }

  toggleSidebar(): void {
    this.sidebarState.update(current => !(current ?? this.narrow()));
  }

  updateContext(patch: Partial<RequestContext>): void {
    this.requestContext.updateContext(patch);
  }
}
