import { Injectable, inject } from '@angular/core';
import { Observable, catchError, of, shareReplay } from 'rxjs';

import { RealtimeService } from '../../core/realtime/realtime.service';
import { BaobabHttpService } from '../../data-access/api/baobab-http.service';
import {
  BaobabAppSummary,
  BaobabSystemStatus,
  RequestContext
} from '../../data-access/models/baobab-api.models';
import { RequestContextService } from '../../core/auth/request-context.service';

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
  private readonly requestContext = inject(RequestContextService);
  private readonly realtime = inject(RealtimeService);

  readonly status$: Observable<BaobabSystemStatus> = this.http
    .getSystemStatus()
    .pipe(catchError(() => of(EMPTY_STATUS)), shareReplay(1));

  readonly apps$: Observable<BaobabAppSummary[]> = this.http
    .getApps()
    .pipe(catchError(() => of([])), shareReplay(1));

  readonly context = this.requestContext.context;
  readonly notifications$ = this.realtime.notifications$;
  readonly realtimeConnection$ = this.realtime.connection$;

  connectRealtime(): void {
    this.realtime.connect();
  }

  dismissNotification(createdAt: string): void {
    this.realtime.dismiss(createdAt);
  }

  updateContext(patch: Partial<RequestContext>): void {
    this.requestContext.updateContext(patch);
  }
}
