import { Injectable, inject } from '@angular/core';
import { Observable, catchError, combineLatest, map, of, switchMap } from 'rxjs';
import { DocumentDefinition } from 'vant-flow';

import { RequestContextService } from '../../core/auth/request-context.service';
import { BaobabHttpService } from '../../data-access/api/baobab-http.service';
import { SchemaCacheService } from '../../data-access/cache/schema-cache.service';
import {
  BaobabResourceDefinition,
  BaobabClientScriptDefinition,
  BaobabDocument,
  BaobabDocumentRuntimeDescriptor,
  BaobabDocTypeAuthoringRequest,
  BaobabDocTypeAuthoringRecord
} from '../../data-access/models/baobab-api.models';
import { buildDocumentDefinitionFromSchema } from '../../utils/helpers/document-schema.helper';
import { extractBaobabContract } from '../../utils/helpers/schema-flattener';
import { applyBaobabRuntimeHints } from '../../utils/helpers/vant-schema-runtime.helper';
import { NEW_DOCUMENT_KEY } from '../../utils/constants/routes.const';

export interface ActivityItem {
  title: string;
  detail: string;
  timestamp: string;
  changes?: Array<{
    field: string;
    from: string;
    to: string;
  }>;
}

export interface DocumentViewVm {
  doctype: string;
  documentName: string | null;
  builderMode: boolean;
  schemaDocument: DocumentDefinition;
  detachedClientScript: string | null;
  extractedContract: ReturnType<typeof extractBaobabContract>;
  resourceLabel: string;
  record: BaobabDocument | null;
  activity: ActivityItem[];
  metadata: Record<string, unknown>;
  scriptEditor: BaobabDocumentRuntimeDescriptor['script_editor'] | null;
}

@Injectable({ providedIn: 'root' })
export class DocumentViewFacade {
  private readonly http = inject(BaobabHttpService);
  private readonly cache = inject(SchemaCacheService);
  private readonly context = inject(RequestContextService);

  load(doctype: string, name: string | null, mode: string | null): Observable<DocumentViewVm> {
    return this.cache.getSchema(doctype).pipe(
      switchMap(schema =>
        combineLatest({
          schema: of(schema),
          authoring: this.cache.getAuthoring(doctype).pipe(catchError(() => of(null))),
          runtime: this.cache.getFormRuntime(doctype).pipe(catchError(() => of(null))),
          record:
            name && name !== NEW_DOCUMENT_KEY
              ? this.http.getDocument(doctype, name).pipe(catchError(() => of(null)))
              : of(null)
        })
      ),
      map(({ schema, authoring, runtime, record }) =>
        this.toVm(doctype, name, mode, schema, authoring, runtime, record)
      )
    );
  }

  saveAuthoring(
    doctype: string,
    request: BaobabDocTypeAuthoringRequest
  ): Observable<BaobabDocTypeAuthoringRecord> {
    return this.http.saveAuthoring(doctype, request);
  }

  saveDocument(
    doctype: string,
    name: string | null,
    payload: Record<string, unknown>
  ): Observable<BaobabDocument> {
    return this.http.saveDocument(doctype, name, payload);
  }

  invalidate(doctype: string): void {
    this.cache.invalidate(doctype);
  }

  private toVm(
    doctype: string,
    name: string | null,
    mode: string | null,
    schema: BaobabResourceDefinition,
    authoring: BaobabDocTypeAuthoringRecord | null,
    runtime: BaobabDocumentRuntimeDescriptor | null,
    record: BaobabDocument | null
  ): DocumentViewVm {
    const schemaDocument =
      applyBaobabRuntimeHints(
        authoring?.vant_schema ?? runtime?.vant_schema ?? buildDocumentDefinitionFromSchema(schema)
      );
    const detachedClientScript = this.resolveClientScript(
      authoring?.client_script ?? runtime?.client_script ?? null
    );

    return {
      doctype,
      documentName: name && name !== NEW_DOCUMENT_KEY ? name : null,
      builderMode: mode === 'dev',
      schemaDocument,
      detachedClientScript,
      extractedContract: extractBaobabContract(schemaDocument),
      resourceLabel: schema.resource_label,
      record,
      activity: this.buildActivity(record),
      metadata: {
        currentUser: { name: this.context.actor() },
        tenant: { id: this.context.tenantId() },
        document_type: doctype,
        document_name: name,
        document_id: record?.['id'] ?? null
      },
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
        title: 'Created',
        detail: `Created by ${String(record['created_by'] ?? 'system')}.`,
        timestamp: String(record['created_at'] ?? 'Unknown')
      },
      {
        title: 'Modified',
        detail: `Last modified by ${String(record['modified_by'] ?? 'system')}.`,
        timestamp: String(record['modified_at'] ?? 'Unknown')
      }
    ];
  }
}
