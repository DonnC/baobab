import { HttpClient, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';

import { silentHttpContext } from '../../core/interceptors/http-context-tokens';
import {
  API_BASE_URL,
  SYSTEM_APPS_PATH,
  SYSTEM_STATUS_PATH,
  buildDocumentAuthoringPath,
  buildDocumentClientScriptPath,
  buildDocumentCollectionPath,
  buildDocumentFormRuntimePath,
  buildDocumentItemPath,
  buildDocumentSchemaPath
} from '../../utils/constants/api-endpoints.const';
import {
  BaobabAppSummary,
  BaobabClientScriptDefinition,
  BaobabDocument,
  BaobabDocumentRuntimeDescriptor,
  BaobabDocTypeAuthoringRequest,
  BaobabDocTypeAuthoringRecord,
  BaobabResourceDefinition,
  BaobabSystemStatus
} from '../models/baobab-api.models';

@Injectable({ providedIn: 'root' })
export class BaobabHttpService {
  private readonly http = inject(HttpClient);

  getSystemStatus(): Observable<BaobabSystemStatus> {
    return this.http.get<BaobabSystemStatus>(this.toUrl(SYSTEM_STATUS_PATH), {
      context: silentHttpContext()
    });
  }

  getApps(limit?: number, offset?: number): Observable<BaobabAppSummary[]> {
    let params = new HttpParams();
    if (limit !== undefined) {
      params = params.set('limit', limit);
    }
    if (offset !== undefined) {
      params = params.set('offset', offset);
    }

    return this.http.get<BaobabAppSummary[]>(this.toUrl(SYSTEM_APPS_PATH), {
      params,
      context: silentHttpContext()
    });
  }

  getSchema(doctype: string): Observable<BaobabResourceDefinition> {
    return this.http.get<BaobabResourceDefinition>(this.toUrl(buildDocumentSchemaPath(doctype)));
  }

  getAuthoring(doctype: string): Observable<BaobabDocTypeAuthoringRecord> {
    return this.http.get<BaobabDocTypeAuthoringRecord>(
      this.toUrl(buildDocumentAuthoringPath(doctype))
    );
  }

  saveAuthoring(
    doctype: string,
    payload: BaobabDocTypeAuthoringRequest
  ): Observable<BaobabDocTypeAuthoringRecord> {
    return this.http.put<BaobabDocTypeAuthoringRecord>(
      this.toUrl(buildDocumentAuthoringPath(doctype)),
      payload
    );
  }

  getClientScript(doctype: string): Observable<BaobabClientScriptDefinition> {
    return this.http.get<BaobabClientScriptDefinition>(
      this.toUrl(buildDocumentClientScriptPath(doctype))
    );
  }

  saveClientScript(
    doctype: string,
    payload: BaobabClientScriptDefinition
  ): Observable<BaobabClientScriptDefinition> {
    return this.http.put<BaobabClientScriptDefinition>(
      this.toUrl(buildDocumentClientScriptPath(doctype)),
      payload
    );
  }

  getFormRuntime(doctype: string): Observable<BaobabDocumentRuntimeDescriptor> {
    return this.http.get<BaobabDocumentRuntimeDescriptor>(
      this.toUrl(buildDocumentFormRuntimePath(doctype))
    );
  }

  getList(
    doctype: string,
    filters: Record<string, string | number> = {}
  ): Observable<BaobabDocument[]> {
    const params = Object.entries(filters).reduce((current, [key, value]) => {
      if (value === null || value === undefined || value === '') {
        return current;
      }

      return current.set(key, value);
    }, new HttpParams());

    return this.http.get<BaobabDocument[]>(this.toUrl(buildDocumentCollectionPath(doctype)), {
      params
    });
  }

  getListPage(
    doctype: string,
    limit: number,
    offset: number,
    filters: Record<string, string | number> = {}
  ): Observable<BaobabDocument[]> {
    return this.getList(doctype, {
      ...filters,
      limit,
      offset
    });
  }

  getDocument(doctype: string, name: string): Observable<BaobabDocument> {
    return this.http.get<BaobabDocument>(this.toUrl(buildDocumentItemPath(doctype, name)));
  }

  createDocument(doctype: string, payload: Record<string, unknown>): Observable<BaobabDocument> {
    return this.http.post<BaobabDocument>(this.toUrl(buildDocumentCollectionPath(doctype)), payload);
  }

  updateDocument(
    doctype: string,
    name: string,
    payload: Record<string, unknown>
  ): Observable<BaobabDocument> {
    return this.http.put<BaobabDocument>(this.toUrl(buildDocumentItemPath(doctype, name)), payload);
  }

  saveDocument(
    doctype: string,
    name: string | null,
    payload: Record<string, unknown>
  ): Observable<BaobabDocument> {
    return name ? this.updateDocument(doctype, name, payload) : this.createDocument(doctype, payload);
  }

  private toUrl(path: string): string {
    return `${API_BASE_URL}${path}`;
  }
}
