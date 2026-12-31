import { Injectable, inject } from '@angular/core';
import { Observable, combineLatest, map } from 'rxjs';

import { SchemaCacheService } from '../../data-access/cache/schema-cache.service';
import {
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
  private readonly cache = inject(SchemaCacheService);

  load(appId: string): Observable<ModuleHomeVm> {
    return combineLatest({
      status: this.cache.getSystemStatus(),
      apps: this.cache.getApps(),
      documents: this.cache.getAppDocumentSummaries(appId)
    }).pipe(map(({ status, apps, documents }) => {
      const app = apps.find(candidate => candidate.appId === appId);
      return {
        appId,
        appLabel: app?.appLabel ?? appId,
        documents: buildModuleDocumentSummaries(appId, documents, status),
        canDesignModule: resolveModulePermission(status, appId).design
      };
    }));
  }
}
