import { AsyncPipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { toSignal } from '@angular/core/rxjs-interop';
import { catchError, forkJoin, map, of, switchMap } from 'rxjs';

import { RequestContextService } from '../../core/auth/request-context.service';
import { SchemaCacheService } from '../../data-access/cache/schema-cache.service';
import { BaobabResourceDefinition, WorkspaceDocumentSummary } from '../../data-access/models/baobab-api.models';
import { buildModuleDocumentSummaries } from '../../utils/helpers/workspace-catalog.helper';
import { IconComponent } from '../../shared/ui/icon/icon.component';
import {
  APP_ROUTE,
  DESK_ROUTE,
  MODULE_ROUTE
} from '../../utils/constants/routes.const';
import { ShellStateService } from '../shell/shell-state.service';

@Component({
  selector: 'app-dev-home',
  imports: [AsyncPipe, RouterLink, IconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './dev-home.component.html'
})
export class DevHomeComponent {
  protected readonly state = inject(ShellStateService);
  protected readonly deskRoute = DESK_ROUTE;
  protected readonly moduleRoute = MODULE_ROUTE;
  protected readonly appRoute = APP_ROUTE;
  private readonly actor = inject(RequestContextService).actor;
  private readonly cache = inject(SchemaCacheService);

  /** Each app's documents the user can open, for quick links. Child tables are left out. */
  protected readonly documentsByApp = toSignal(
    this.cache.getSystemStatus().pipe(
      switchMap(status => forkJoin(
        status.loaded_document_types.map(type => this.cache.getSchema(type).pipe(catchError(() => of(null))))
      ).pipe(
        map(schemas => {
          const loaded = schemas.filter((schema): schema is BaobabResourceDefinition => schema !== null);
          const byApp: Partial<Record<string, WorkspaceDocumentSummary[]>> = {};
          for (const appId of new Set(loaded.map(schema => schema.module))) {
            byApp[appId] = buildModuleDocumentSummaries(appId, loaded, status)
              .filter(document => document.canRead && !document.isChild);
          }
          return byApp;
        })
      ))
    ),
    { initialValue: {} as Partial<Record<string, WorkspaceDocumentSummary[]>> }
  );

  protected readonly query = signal('');

  protected matching<T extends { appLabel: string; appId: string; description?: string }>(sections: T[]): T[] {
    const query = this.query().trim().toLowerCase();
    return query
      ? sections.filter(section => `${section.appLabel} ${section.appId} ${section.description ?? ''}`.toLowerCase().includes(query))
      : sections;
  }

  protected readonly greeting = computed(() => {
    const hour = new Date().getHours();
    const part = hour < 12 ? 'Good morning' : hour < 18 ? 'Good afternoon' : 'Good evening';
    const name = this.actor().split('@')[0].split(/[._-]/)[0];
    return name ? `${part}, ${name.charAt(0).toUpperCase()}${name.slice(1)}` : part;
  });
}
