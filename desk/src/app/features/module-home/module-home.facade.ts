import { Injectable, inject } from '@angular/core';
import { Observable, catchError, combineLatest, forkJoin, map, of, switchMap } from 'rxjs';

import { BaobabHttpService } from '../../data-access/api/baobab-http.service';
import { SchemaCacheService } from '../../data-access/cache/schema-cache.service';
import {
  BaobabAppSummary,
  BaobabResourceDefinition,
  BaobabSystemStatus,
  WorkspaceDocumentSummary
} from '../../data-access/models/baobab-api.models';
import { buildModuleDocumentSummaries, resolveModulePermission } from '../../utils/helpers/workspace-catalog.helper';

export interface ModuleHomeVm {
  appId: string;
  appLabel: string;
  documents: WorkspaceDocumentSummary[];
  canDesignModule: boolean;
}

@Injectable({ providedIn: 'root' })
export class ModuleHomeFacade {
  private readonly http = inject(BaobabHttpService);
  private readonly cache = inject(SchemaCacheService);

  load(appId: string): Observable<ModuleHomeVm> {
    return combineLatest({
      status: this.cache.getSystemStatus(),
      apps: this.cache.getApps()
    }).pipe(
      switchMap(({ status, apps }) =>
        forkJoin(
          status.loaded_document_types.map(documentType =>
            this.cache.getSchema(documentType).pipe(catchError(() => of(null)))
          )
        ).pipe(map(schemas => this.toVm(appId, status, apps, schemas.filter(this.isSchema))))
      )
    );
  }

  private toVm(
    appId: string,
    status: BaobabSystemStatus,
    apps: BaobabAppSummary[],
    schemas: BaobabResourceDefinition[]
  ): ModuleHomeVm {
    const app = apps.find(candidate => candidate.appId === appId);
    return {
      appId,
      appLabel: app?.appLabel ?? appId,
      documents: buildModuleDocumentSummaries(appId, schemas, status),
      canDesignModule: resolveModulePermission(status, appId).design
    };
  }

  private isSchema(
    schema: BaobabResourceDefinition | null
  ): schema is BaobabResourceDefinition {
    return schema !== null;
  }
}
