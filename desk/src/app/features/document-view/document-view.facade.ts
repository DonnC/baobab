import { Injectable, inject } from '@angular/core';
import { composeRuntimeMetadata } from '../../utils/helpers/runtime-metadata.helper';
import { Observable, catchError, combineLatest, forkJoin, map, of, switchMap } from 'rxjs';
import { DocumentDefinition, composeForm } from 'vant-flow';

import { RequestContextService } from '../../core/auth/request-context.service';
import { BaobabHttpService } from '../../data-access/api/baobab-http.service';
import { SchemaCacheService } from '../../data-access/cache/schema-cache.service';
import {
  BaobabResourceDefinition,
  BaobabSystemStatus,
  BaobabClientScriptDefinition,
  BaobabDocument,
  BaobabDocumentRuntimeDescriptor,
  BaobabDocumentAuthoringRequest,
  BaobabDocumentAuthoringRecord
} from '../../data-access/models/baobab-api.models';
import { buildDocumentDefinitionFromSchema } from '../../utils/helpers/document-schema.helper';
import { extractBaobabContract } from '../../utils/helpers/schema-flattener';
import { applyBaobabRuntimeHints, collectChildRuntimeTargets } from '../../utils/helpers/vant-schema-runtime.helper';
import { NEW_DOCUMENT_KEY } from '../../utils/constants/routes.const';
import { formatExceptionLogRecordForDisplay } from '../../utils/helpers/exception-log-display.helper';
import { RecordAccess, RecordSharingService } from '../sharing/record-sharing.service';
import { BaobabMediaService } from './baobab-media.service';

export interface ActivityItem {
  id?: string;
  title: string;
  /** Who did it; the avatar shows their initials. */
  actor?: string;
  kind?: 'created' | 'modified' | 'changed';
  detail: string;
  timestamp: string;
  changes?: Array<{
    field: string;
    from: string;
    to: string;
    codeDiff?: Array<{
      type: 'added' | 'removed' | 'unchanged';
      lineNumber: number | null;
      content: string;
    }>;
  }>;
}

export interface DocumentViewVm {
  documentType: string;
  documentName: string | null;
  builderMode: boolean;
  schemaDocument: DocumentDefinition;
  detachedClientScript: string | null;
  extractedContract: ReturnType<typeof extractBaobabContract>;
  resourceLabel: string;
  record: BaobabDocument | null;
  /** What the user may do with this record; null when unknown, and the server then decides on saving. */
  access: RecordAccess | null;
  activity: ActivityItem[];
  metadata: Record<string, unknown>;
  scriptEditor: BaobabDocumentRuntimeDescriptor['script_editor'] | null;
}

@Injectable({ providedIn: 'root' })
export class DocumentViewFacade {
  private readonly http = inject(BaobabHttpService);
  private readonly cache = inject(SchemaCacheService);
  private readonly context = inject(RequestContextService);
  private readonly mediaService = inject(BaobabMediaService);
  private readonly sharing = inject(RecordSharingService);
  private readonly primedDocuments = new Map<string, BaobabDocument>();

  load(documentType: string, name: string | null, mode: string | null): Observable<DocumentViewVm> {
    return this.cache.getSchema(documentType, true).pipe(
      switchMap(schema =>
        combineLatest({
          schema: of(schema),
          // Only the builder needs the authoring record, and only designers may read it; records use the runtime.
          authoring: mode === 'dev'
            ? this.cache.getAuthoring(documentType).pipe(catchError(() => of(null)))
            : of(null),
          runtime: this.cache.getFormRuntime(documentType).pipe(catchError(() => of(null))),
          status: this.cache.getSystemStatus().pipe(catchError(() => of(null))),
          record:
            name && name !== NEW_DOCUMENT_KEY
              ? this.loadDocumentRecord(documentType, name, mode === 'dev')
              : of(null),
          access:
            name && name !== NEW_DOCUMENT_KEY && mode !== 'dev'
              ? this.sharing.access(documentType, name).pipe(catchError(() => of(null)))
              : of(null)
        })
      ),
      switchMap(({ schema, authoring, runtime, status, record, access }) => {
        // The builder designs the original form; records show it with other apps' customizations composed on top.
        const baseDocument = authoring?.vant_schema
          ?? (runtime ? composeForm(runtime.vant_schema, runtime.customizations ?? []).document : null)
          ?? buildDocumentDefinitionFromSchema(schema);
        const childTargets = collectChildRuntimeTargets(baseDocument);
        const childSchemas$ = childTargets.length === 0
          ? of(new Map<string, BaobabResourceDefinition | null>())
          : forkJoin(
              childTargets.map(target =>
                this.cache.getSchema(target, true).pipe(
                  map(childSchema => [target, childSchema] as const),
                  catchError(() => of([target, null] as const))
                )
              )
            ).pipe(map(entries => new Map<string, BaobabResourceDefinition | null>(entries)));

        return childSchemas$.pipe(
          switchMap(childSchemas => {
            const schemaDocument = applyBaobabRuntimeHints(baseDocument, childSchemas, record ?? {});
            return this.mediaService.hydrateInitialRecord(schemaDocument, record).pipe(
              map(hydratedRecord => formatExceptionLogRecordForDisplay(documentType, hydratedRecord)),
              map(hydratedRecord => this.toVm(documentType, name, mode, schema, authoring, runtime, hydratedRecord, schemaDocument, access, status))
            );
          })
        );
      }),
    );
  }

  saveAuthoring(
    documentType: string,
    request: BaobabDocumentAuthoringRequest
  ): Observable<BaobabDocumentAuthoringRecord> {
    return this.http.saveAuthoring(documentType, request);
  }

  saveDocument(
    documentType: string,
    name: string | null,
    payload: Record<string, unknown>
  ): Observable<BaobabDocument> {
    return this.http.saveDocument(documentType, name, payload);
  }

  invalidate(documentType: string): void {
    this.cache.invalidate(documentType);
  }

  primeDocument(documentType: string, record: BaobabDocument): void {
    const name = typeof record['name'] === 'string' ? record['name'] : null;
    if (!name) {
      return;
    }
    this.primedDocuments.set(this.documentKey(documentType, name), record);
  }

  private toVm(
    documentType: string,
    name: string | null,
    mode: string | null,
    schema: BaobabResourceDefinition,
    authoring: BaobabDocumentAuthoringRecord | null,
    runtime: BaobabDocumentRuntimeDescriptor | null,
    record: BaobabDocument | null,
    schemaDocument: DocumentDefinition,
    access: RecordAccess | null,
    status: BaobabSystemStatus | null = null
  ): DocumentViewVm {
    const detachedClientScript = this.resolveClientScript(
      authoring?.client_script ?? runtime?.client_script ?? null
    );
    const runtimeMetadata = composeRuntimeMetadata({ ...(runtime?.runtime_metadata ?? {}) }, status);
    const lifecycle = {
      ...((runtimeMetadata['lifecycle'] as Record<string, unknown> | null) ?? {}),
      is_new: !record?.['id'] && (!name || name === NEW_DOCUMENT_KEY),
      readonly: Boolean(schema.read_only)
    };
    const metadata = {
      ...runtimeMetadata,
      read_only: Boolean(schema.read_only),
      currentUser: runtimeMetadata['currentUser'] ?? { name: this.context.actor() },
      tenant: runtimeMetadata['tenant'] ?? { id: this.context.tenantId() },
      document_type: runtimeMetadata['document_type'] ?? documentType,
      document_name: runtimeMetadata['document_name'] ?? name,
      document_id: record?.['id'] ?? runtimeMetadata['document_id'] ?? null,
      module: runtimeMetadata['module'] ?? schema.module,
      lifecycle
    };

    return {
      documentType,
      documentName: name && name !== NEW_DOCUMENT_KEY ? name : null,
      builderMode: mode === 'dev',
      schemaDocument,
      detachedClientScript,
      extractedContract: extractBaobabContract(schemaDocument),
      resourceLabel: schema.resource_label,
      record,
      access,
      activity: this.buildActivity(record),
      metadata,
      scriptEditor: runtime?.script_editor ?? null
    };
  }

  private resolveClientScript(script: BaobabClientScriptDefinition | null): string | null {
    return script?.enabled ? script.script : null;
  }

  private buildActivity(record: BaobabDocument | null): ActivityItem[] {
    if (!record) {
      return [
        {
          title: 'New Document',
          detail: 'This document has not been saved yet.',
          timestamp: 'Not yet created'
        }
      ];
    }

    return [
      {
        title: String(record['created_by'] ?? 'system'),
        actor: String(record['created_by'] ?? 'system'),
        detail: 'Created this record.',
        timestamp: String(record['created_at'] ?? 'Unknown'),
        kind: 'created'
      },
      {
        title: String(record['modified_by'] ?? 'system'),
        actor: String(record['modified_by'] ?? 'system'),
        detail: 'Last changed this record.',
        timestamp: String(record['modified_at'] ?? 'Unknown'),
        kind: 'modified'
      }
    ];
  }

  /** A record that cannot be opened is the caller's to explain, except in the builder, which works without one. */
  private loadDocumentRecord(documentType: string, name: string, optional: boolean): Observable<BaobabDocument | null> {
    const key = this.documentKey(documentType, name);
    const primed = this.primedDocuments.get(key);
    if (primed) {
      this.primedDocuments.delete(key);
      return of(primed);
    }
    const record$ = this.http.getDocument(documentType, name, true);
    return optional ? record$.pipe(catchError(() => of(null))) : record$;
  }

  private documentKey(documentType: string, name: string): string {
    return `${documentType}::${name}`;
  }
}
