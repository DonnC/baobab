import { Observable, catchError, combineLatest, forkJoin, map, of, switchMap } from 'rxjs';
import { WorkspaceDocumentSummary } from '../../data-access/models/baobab-api.models';
import { SchemaCacheService } from '../../data-access/cache/schema-cache.service';
import { ShellStateService } from '../shell/shell-state.service';
import { CLIENT_SCRIPT_DOCUMENT_TYPE } from '../../utils/constants/document-fields.const';
import { DEV_MODE_VALUE } from '../../utils/constants/routes.const';

/** Where a form is: its document type and whether the builder is open. */
export interface DocumentRouteState { documentType: string; name: string | null; mode: string | null }

/**
 * The loaded document types, for the builder's link and script pickers. Read only in the builder or on a Client
 * Script, where they are offered; an ordinary form never asks for them.
 */
export function documentChoices(shellState: ShellStateService, schemaCache: SchemaCacheService,
                                routeState$: Observable<DocumentRouteState>): Observable<WorkspaceDocumentSummary[]> {
  return combineLatest([shellState.status$, routeState$]).pipe(
    switchMap(([status, routeState]) => {
      const needed = routeState.mode === DEV_MODE_VALUE || routeState.documentType === CLIENT_SCRIPT_DOCUMENT_TYPE;
      if (!needed || status.loaded_document_types.length === 0) return of([]);
      return forkJoin(status.loaded_document_types.map(documentType => combineLatest({
        schema: schemaCache.getSchema(documentType).pipe(catchError(() => of(null))),
        authoring: schemaCache.getAuthoring(documentType).pipe(catchError(() => of(null)))
      }))).pipe(map(records => records.flatMap(({ schema, authoring }) => schema === null ? [] : [{
        documentType: schema.resource_name,
        label: schema.resource_label,
        module: schema.module,
        description: schema.resource_label,
        icon: 'folder',
        accent: 'slate',
        isSystem: false,
        isChild: authoring?.extracted_schema?.is_child_table ?? false
      } satisfies WorkspaceDocumentSummary])));
    })
  );
}
