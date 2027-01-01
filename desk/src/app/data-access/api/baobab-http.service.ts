import { HttpClient, HttpContext, HttpParams, HttpResourceRequest } from '@angular/common/http';
import { NOTIFICATION_OPTIONS_PATH, NotificationSetupOptions } from '../../features/notifications/notification-form-options';
import { Injectable, inject } from '@angular/core';
import { Observable, map, throwError } from 'rxjs';

import { countedUpTo, totalCount, totalMore } from './page-resource';
import { HANDLES_RECORD_CONFLICT, silentHttpContext } from '../../core/interceptors/http-context-tokens';
import {
  BAOBAB_FILE_UPLOAD_FORM_ATTACHMENT_DRAFT_ID,
  BAOBAB_FILE_UPLOAD_FORM_DOCUMENT_ID,
  BAOBAB_FILE_UPLOAD_FORM_DOCUMENT_TYPE,
  BAOBAB_FILE_UPLOAD_FORM_FILE,
  BAOBAB_FILE_UPLOAD_FORM_FOLDER_PATH,
  BAOBAB_FILE_UPLOAD_FORM_IS_PRIVATE,
  BAOBAB_FILE_UPLOAD_FORM_STORAGE_PROVIDER
} from '../../utils/constants/baobab-media.const';
import {
  DOCUMENT_TYPE_API_PREFIX,
  API_BASE_URL,
  FILE_UPLOAD_PATH,
  SYSTEM_APPS_PATH,
  SYSTEM_STATUS_PATH,
  WEB_PAGE_PUBLIC_RESOLVE_PATH,
  WEB_PAGE_RESOLVE_PATH,
  buildFileMetadataPath,
  buildDocumentAuthoringPath,
  buildDocumentDefinitionPath,
  buildDocumentClientScriptPath,
  buildDocumentCollectionPath,
  buildDocumentFormRuntimePath,
  buildDocumentCustomizationsPath,
  buildFileContentPath,
  buildDocumentItemPath,
  buildDocumentSchemaPath
} from '../../utils/constants/api-endpoints.const';
import {
  BaobabAppSummary,
  BaobabDocumentSummary,
  FieldTypes,
  BaobabClientScriptDefinition,
  BaobabDocument,
  BaobabDocumentRuntimeDescriptor,
  BaobabDocumentAuthoringRequest,
  BaobabDocumentAuthoringRecord,
  BaobabResourceDefinition,
  BaobabStoredMedia,
  BaobabSystemStatus,
  BaobabWebPageRuntime,
  BaobabAppPages,
  BaobabCustomizationView,
  BaobabTreeNodeRef
} from '../models/baobab-api.models';
import type { VfFormCustomization } from 'vant-flow';

/** A method callers may run on a document: the permission it needs, and whether the current user holds it. */
export interface BaobabDocumentAction {
  method: string;
  permission: string;
  custom: boolean;
  allowed: boolean;
}

export interface BaobabListRequest {
  fields?: string[];
  limit: number;
  offset: number;
  /** [field, operator, value] triples. */
  filters?: Array<[string, string, string | string[]]>;
  /** Text to find in any of these fields. */
  search?: { text: string; fields: string[] };
  /** `false` leaves out the total, which costs as much as the search on a large table. */
  count?: boolean;
  orderBy?: string | null;
  order?: 'asc' | 'desc';
  /** The cursor of the page before (its `next`): the server seeks to this page instead of skipping `offset` rows. */
  after?: string | null;
}

export interface BaobabListResult {
  rows: BaobabDocument[];
  /** Matching records across every page, or null when the storage cannot count them. */
  total: number | null;
  /** Set when more records match than the server counts: at least this many (1,000). */
  atLeast?: number | null;
  /** On a full page, the cursor of the page after it; pass it as `after`. */
  next?: string | null;
}

@Injectable({ providedIn: 'root' })
export class BaobabHttpService {
  private readonly http = inject(HttpClient);

  getLookupOptions(
    path: string,
    query: string,
    limit: number,
    filters: Record<string, string | number> = {}
  ): Observable<{ items?: Array<Record<string, unknown>> }> {
    let params = new HttpParams()
      .set('q', query)
      .set('limit', limit);

    for (const [key, value] of Object.entries(filters)) {
      if (value === null || value === undefined || value === '') {
        continue;
      }
      params = params.set(`filters.${key}`, value);
    }

    return this.http.get<{ items?: Array<Record<string, unknown>> }>(this.toUrl(path), { params });
  }

  getSystemStatus(): Observable<BaobabSystemStatus> {
    return this.http.get<BaobabSystemStatus>(this.toUrl(SYSTEM_STATUS_PATH), {
      context: silentHttpContext()
    });
  }

  /** Whether the user may send notifications, and outside Baobab. */
  getNotificationAccess(): Observable<{ can_send: boolean; can_send_external: boolean }> {
    return this.http.get<{ can_send: boolean; can_send_external: boolean }>(this.toUrl('/api/notifications/access'), { context: silentHttpContext() });
  }

  /** How each field of a document is shown, for lists: no need for the whole form design. */
  getFieldTypes(documentType: string): Observable<FieldTypes> {
    return this.http.get<FieldTypes>(this.toUrl(`${DOCUMENT_TYPE_API_PREFIX}/${encodeURIComponent(documentType)}/field-types`),
      { context: silentHttpContext() });
  }

  /** Titles of records by id, for showing links: only records the user may read come back. */
  getTitles(documentType: string, ids: string[]): Observable<Record<string, string>> {
    return this.http.get<Record<string, string>>(this.toUrl(`${DOCUMENT_TYPE_API_PREFIX}/${encodeURIComponent(documentType)}/titles`),
      { params: new HttpParams().set('ids', ids.join(',')), context: silentHttpContext() });
  }

  /** The readable records above one record of a tree type, top first. */
  getTreeAncestors(documentType: string, name: string): Observable<BaobabTreeNodeRef[]> {
    return this.http.get<BaobabTreeNodeRef[]>(this.treeUrl(documentType, 'ancestors'), { params: new HttpParams().set('name', name) });
  }

  /** Where each of up to 50 records sits: its readable ancestors, top first. */
  getTreePaths(documentType: string, names: string[]): Observable<Record<string, BaobabTreeNodeRef[]>> {
    return this.http.post<Record<string, BaobabTreeNodeRef[]>>(this.treeUrl(documentType, 'paths'), names, { context: silentHttpContext() });
  }

  /** How many readable records sit directly under each id (up to 200); ids with none are left out. */
  getTreeChildCounts(documentType: string, ids: string[]): Observable<Record<string, number>> {
    return this.http.get<Record<string, number>>(this.treeUrl(documentType, 'child-counts'), { params: new HttpParams().set('ids', ids.join(',')) });
  }

  /** Columns apps add to a tree, with their values for up to 200 records on screen. */
  getTreeColumns(documentType: string, ids: string[]): Observable<{ columns: { key: string; label: string; list?: { document_type: string; field: string; filters?: unknown[][] } }[]; values: Record<string, Record<string, unknown>> }> {
    return this.http.get<{ columns: { key: string; label: string; list?: { document_type: string; field: string; filters?: unknown[][] } }[]; values: Record<string, Record<string, unknown>> }>(
      this.treeUrl(documentType, 'columns'), { params: new HttpParams().set('ids', ids.join(',')), context: silentHttpContext() });
  }

  /** Ids of readable records whose parent the user cannot read, shown as top records. */
  getTreeUnderHidden(documentType: string, limit = 50): Observable<string[]> {
    return this.http.get<string[]>(this.treeUrl(documentType, 'under-hidden'), { params: new HttpParams().set('limit', limit), context: silentHttpContext() });
  }

  private treeUrl(documentType: string, read: string): string {
    return this.toUrl(`${DOCUMENT_TYPE_API_PREFIX}/${encodeURIComponent(documentType)}/tree/${read}`);
  }

  /** Every document type the user may see, without fields. */
  getDocumentSummaries(module?: string): Observable<BaobabDocumentSummary[]> {
    return this.http.get<BaobabDocumentSummary[]>(this.toUrl(DOCUMENT_TYPE_API_PREFIX),
      module ? { params: new HttpParams().set('module', module) } : undefined);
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

  /** Dropdown choices for the notification setup forms. */
  getNotificationOptions(): Observable<NotificationSetupOptions> {
    return this.http.get<NotificationSetupOptions>(this.toUrl(NOTIFICATION_OPTIONS_PATH));
  }

  sendNotification(request: unknown): Observable<{ notification: string }> {
    return this.http.post<{ notification: string }>(this.toUrl('/api/notifications'), request);
  }


  getSchema(documentType: string, silent = false): Observable<BaobabResourceDefinition> {
    return this.http.get<BaobabResourceDefinition>(this.toUrl(buildDocumentSchemaPath(documentType)),
      silent ? { context: silentHttpContext() } : undefined);
  }

  getAuthoring(documentType: string, silent = false): Observable<BaobabDocumentAuthoringRecord> {
    return this.http.get<BaobabDocumentAuthoringRecord>(
      this.toUrl(buildDocumentAuthoringPath(documentType)),
      silent ? { context: silentHttpContext() } : undefined
    );
  }

  saveAuthoring(
    documentType: string,
    payload: BaobabDocumentAuthoringRequest
  ): Observable<BaobabDocumentAuthoringRecord> {
    return this.http.put<BaobabDocumentAuthoringRecord>(
      this.toUrl(buildDocumentAuthoringPath(documentType)),
      payload
    );
  }

  /** Where the database differs from a document's design. */
  getSchemaDifferences(documentType: string): Observable<{ differences: { field?: string; kind: string; detail: string; needs_action: boolean }[] }> {
    return this.http.get<{ differences: { field?: string; kind: string; detail: string; needs_action: boolean }[] }>(
      this.toUrl('/api/system/schema'), { params: { document: documentType }, context: silentHttpContext() });
  }

  deleteDocumentDefinition(documentType: string): Observable<void> {
    return this.http.delete<void>(this.toUrl(buildDocumentDefinitionPath(documentType)));
  }

  getClientScript(documentType: string, silent = false): Observable<BaobabClientScriptDefinition> {
    return this.http.get<BaobabClientScriptDefinition>(
      this.toUrl(buildDocumentClientScriptPath(documentType)),
      silent ? { context: silentHttpContext() } : undefined
    );
  }

  saveClientScript(
    documentType: string,
    payload: BaobabClientScriptDefinition
  ): Observable<BaobabClientScriptDefinition> {
    return this.http.put<BaobabClientScriptDefinition>(
      this.toUrl(buildDocumentClientScriptPath(documentType)),
      payload
    );
  }

  getCustomizations(documentType: string): Observable<BaobabCustomizationView> {
    return this.http.get<BaobabCustomizationView>(this.toUrl(buildDocumentCustomizationsPath(documentType)));
  }

  /** Replaces one app's customization of a document; the reply is what was saved, with fixed names. */
  saveCustomization(documentType: string, appId: string, customization: VfFormCustomization): Observable<VfFormCustomization> {
    return this.http.put<VfFormCustomization>(this.toUrl(buildDocumentCustomizationsPath(documentType, appId)), customization);
  }

  getFormRuntime(documentType: string): Observable<BaobabDocumentRuntimeDescriptor> {
    return this.http.get<BaobabDocumentRuntimeDescriptor>(
      this.toUrl(buildDocumentFormRuntimePath(documentType))
    );
  }

  /** Every document's own actions (approve, dispatch...), for granting them to roles. */
  getAllDocumentActions(): Observable<Record<string, string[]>> {
    return this.http.get<Record<string, string[]>>(this.toUrl('/api/core/document/actions'));
  }

  /** The methods callers may run on a document, the permission each needs and whether the user holds it. */
  getDocumentActions(documentType: string, silent = false): Observable<BaobabDocumentAction[]> {
    return this.http.get<BaobabDocumentAction[]>(
      this.toUrl(`/api/core/document/${encodeURIComponent(documentType)}/actions`),
      silent ? { context: silentHttpContext() } : undefined
    );
  }

  getList(
    documentType: string,
    filters: Record<string, string | number> = {}
  ): Observable<BaobabDocument[]> {
    const params = Object.entries(filters).reduce((current, [key, value]) => {
      if (value === null || value === undefined || value === '') {
        return current;
      }

      return current.set(key, value);
    }, new HttpParams());

    return this.http.get<BaobabDocument[]>(this.toUrl(buildDocumentCollectionPath(documentType)), {
      params
    });
  }

  getListPage(
    documentType: string,
    limit: number,
    offset: number,
    filters: Record<string, string | number> = {}
  ): Observable<BaobabDocument[]> {
    return this.getList(documentType, {
      ...filters,
      limit,
      offset
    });
  }

  /**
   * One page of a list, filtered and sorted on the server, with the number of matching records across
   * every page when the document's storage can count them.
   */
  getListResult(documentType: string, request: BaobabListRequest): Observable<BaobabListResult> {
    const { url, params, context } = this.listRequest(documentType, request);
    return this.http.get<BaobabDocument[]>(url, { params, context, observe: 'response' })
      .pipe(map(response => ({
        rows: response.body ?? [],
        total: totalCount(response.headers),
        atLeast: totalMore(response.headers) ? countedUpTo(response.headers) : null,
        next: response.headers.get('X-Next-Cursor')
      })));
  }

  /** Starts a background export of a list with its filters, columns and order; the file comes in a notification. */
  startListExport(documentType: string, request: {
    columns: Array<{ key: string; label: string }>;
    filters: BaobabListRequest['filters'];
    orderBy?: string | null;
    descending?: boolean;
    format: 'csv' | 'xlsx' | 'pdf';
  }): Observable<{ job: string }> {
    return this.http.post<{ job: string }>(this.toUrl(`/api/reports/list/${encodeURIComponent(documentType)}/export`), {
      columns: request.columns,
      filters: request.filters ?? [],
      order_by: request.orderBy ?? null,
      descending: request.descending ?? false,
      format: request.format
    });
  }

  /** The request behind {@link getListResult}, for pages that load through `pageResource`. */
  listRequest(documentType: string, request: BaobabListRequest) {
    let params = new HttpParams().set('limit', request.limit).set('offset', request.offset);
    if (request.fields?.length) params = params.set('fields', request.fields.join(','));
    if (request.filters?.length) {
      params = params.set('filters', JSON.stringify(request.filters));
    }
    if (request.search) {
      params = params.set('search', request.search.text).set('search_in', request.search.fields.join(','));
    }
    if (request.count === false) params = params.set('count', false);
    if (request.after) params = params.set('after', request.after);
    if (request.orderBy) {
      params = params.set('order_by', request.orderBy).set('order', request.order ?? 'asc');
    }
    return { url: this.toUrl(buildDocumentCollectionPath(documentType)), params, context: silentHttpContext() } satisfies HttpResourceRequest;
  }

  /** The request for one record, for pages that load through `pageResource`. */
  documentRequest(documentType: string, name: string): HttpResourceRequest {
    return { url: this.toUrl(buildDocumentItemPath(documentType, name)), context: silentHttpContext() };
  }

  getDocument(documentType: string, name: string, silent = false): Observable<BaobabDocument> {
    return this.http.get<BaobabDocument>(
      this.toUrl(buildDocumentItemPath(documentType, name)),
      silent ? { context: silentHttpContext() } : undefined
    );
  }

  createDocument(documentType: string, payload: Record<string, unknown>): Observable<BaobabDocument> {
    return this.http.post<BaobabDocument>(this.toUrl(buildDocumentCollectionPath(documentType)), payload);
  }

  updateDocument(
    documentType: string,
    name: string,
    payload: Record<string, unknown>,
    context?: HttpContext
  ): Observable<BaobabDocument> {
    return this.http.put<BaobabDocument>(
      this.toUrl(buildDocumentItemPath(documentType, name)),
      payload,
      context ? { context } : undefined
    );
  }

  /** Creates or updates a record. Callers handle a record conflict themselves; see {@link isRecordConflict}. */
  saveDocument(
    documentType: string,
    name: string | null,
    payload: Record<string, unknown>
  ): Observable<BaobabDocument> {
    return name
      ? this.updateDocument(documentType, name, payload, new HttpContext().set(HANDLES_RECORD_CONFLICT, true))
      : this.createDocument(documentType, payload);
  }

  /** Calls a server method marked @BaobabMethod on one record. */
  callMethod(
    documentType: string,
    name: string,
    method: string,
    args: Record<string, unknown> = {}
  ): Observable<unknown> {
    return this.http.post(
      this.toUrl(`${buildDocumentItemPath(documentType, name)}/method/${encodeURIComponent(method)}`),
      args
    );
  }

  /** Sets a user's password; needs the right to edit users. The server checks the password rules. */
  setUserPassword(email: string, password: string): Observable<void> {
    return this.http.put<void>(this.toUrl(`/api/auth/users/${encodeURIComponent(email)}/password`), { password });
  }

  deleteDocument(documentType: string, name: string): Observable<void> {
    return this.http.delete<void>(this.toUrl(buildDocumentItemPath(documentType, name)));
  }

  uploadFile(
    file: File,
    payload: {
      documentType: string;
      documentId?: string | null;
      attachmentDraftId?: string | null;
      isPrivate?: boolean;
      folderPath?: string | null;
      storageProvider?: string | null;
    }
  ): Observable<BaobabStoredMedia> {
    const formData = new FormData();
    formData.append(BAOBAB_FILE_UPLOAD_FORM_FILE, file);
    formData.append(BAOBAB_FILE_UPLOAD_FORM_DOCUMENT_TYPE, payload.documentType);
    if (payload.documentId) {
      formData.append(BAOBAB_FILE_UPLOAD_FORM_DOCUMENT_ID, payload.documentId);
    }
    if (payload.attachmentDraftId) {
      formData.append(BAOBAB_FILE_UPLOAD_FORM_ATTACHMENT_DRAFT_ID, payload.attachmentDraftId);
    }
    formData.append(BAOBAB_FILE_UPLOAD_FORM_IS_PRIVATE, String(payload.isPrivate ?? true));
    if (payload.folderPath) {
      formData.append(BAOBAB_FILE_UPLOAD_FORM_FOLDER_PATH, payload.folderPath);
    }
    if (payload.storageProvider) {
      formData.append(BAOBAB_FILE_UPLOAD_FORM_STORAGE_PROVIDER, payload.storageProvider);
    }

    return this.http.post<BaobabStoredMedia>(this.toUrl(FILE_UPLOAD_PATH), formData);
  }

  /** Several files' details in one read (at most 100): those the user may read, and the ids that are missing. */
  getFiles(fileIds: string[]): Observable<{ files: Record<string, BaobabStoredMedia>; missing: string[] }> {
    return this.http.get<{ files: Record<string, BaobabStoredMedia>; missing: string[] }>(this.toUrl('/api/core/files/metadata'), {
      params: new HttpParams().set('ids', fileIds.join(',')),
      context: silentHttpContext()
    });
  }

  getFile(fileId: string): Observable<BaobabStoredMedia> {
    return this.http.get<BaobabStoredMedia>(this.toUrl(buildFileMetadataPath(fileId)));
  }

  getFileContent(fileId: string): Observable<Blob> {
    return this.http.get(this.toUrl(buildFileContentPath(fileId)), {
      responseType: 'blob'
    });
  }

  resolveWebPage(path: string, isPublic = false): Observable<BaobabWebPageRuntime> {
    return this.http.get<BaobabWebPageRuntime>(this.toUrl(isPublic ? WEB_PAGE_PUBLIC_RESOLVE_PATH : WEB_PAGE_RESOLVE_PATH), {
      params: new HttpParams().set('path', path)
    });
  }

  /** An app's web pages and portals, for its module page. */
  /** Silent: asked for every app, and a person may not be allowed to open one of them. */
  getAppPages(appId: string): Observable<BaobabAppPages> {
    return this.http.get<BaobabAppPages>(this.toUrl(`/api/system/apps/${encodeURIComponent(appId)}/pages`), { context: silentHttpContext() });
  }

  /**
   * A read for web page scripts: any Baobab GET under /api/, answered with the person's own rights. Other paths are
   * refused in the browser; the server still decides what each endpoint returns.
   */
  getApi<T = unknown>(path: string, params: Record<string, string | number> = {}): Observable<T> {
    if (!/^\/api\/[A-Za-z0-9/_\-.%]*$/.test(path) || path.includes('..')) {
      return throwError(() => new Error('baobab.get reads Baobab API paths only, such as /api/usage.'));
    }
    return this.http.get<T>(this.toUrl(path), { params, context: silentHttpContext() });
  }

  private toUrl(path: string): string {
    return `${API_BASE_URL}${path}`;
  }
}
