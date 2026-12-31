import { Injectable, inject } from '@angular/core';
import { Observable, map, shareReplay } from 'rxjs';

import { BaobabHttpService } from '../api/baobab-http.service';
import {
  BaobabDocumentRuntimeDescriptor,
  BaobabDocumentAuthoringRecord,
  BaobabResourceDefinition,
  BaobabSystemStatus,
  BaobabAppPages,
  BaobabAppSummary,
  BaobabDocumentSummary,
  FieldTypes
} from '../models/baobab-api.models';

@Injectable({ providedIn: 'root' })
export class SchemaCacheService {
  private readonly http = inject(BaobabHttpService);
  private readonly schemaCache = new Map<string, { o: Observable<BaobabResourceDefinition>, t: any }>();
  private readonly authoringCache = new Map<string, { o: Observable<BaobabDocumentAuthoringRecord>, t: any }>();
  private readonly fieldTypesCache = new Map<string, { o: Observable<FieldTypes>, t: any }>();
  private readonly runtimeCache = new Map<string, { o: Observable<BaobabDocumentRuntimeDescriptor>, t: any }>();
  private readonly documentCache = new Map<string, { o: Observable<any>, t: any }>();

  private systemStatusCache?: { o: Observable<BaobabSystemStatus>, t: any };
  private appsCache?: { o: Observable<BaobabAppSummary[]>, t: any };
  private notificationAccess?: Observable<{ can_send: boolean; can_send_external: boolean }>;
  private summariesCache?: { o: Observable<BaobabDocumentSummary[]>, t: any };

  /** Silent for documents a screen only refers to: the user may open a record without reaching all it links to. */
  getSchema(documentType: string, silent = false): Observable<BaobabResourceDefinition> {
    return this.ensureCached(documentType, this.schemaCache, () => this.http.getSchema(documentType, silent), 10 * 60 * 1000);
  }

  /** Silent for screens that work without it: authoring needs design rights, which most users lack. */
  getAuthoring(documentType: string, silent = false): Observable<BaobabDocumentAuthoringRecord> {
    return this.ensureCached(documentType, this.authoringCache, () => this.http.getAuthoring(documentType, silent), 10 * 60 * 1000);
  }

  /** How a document's fields are shown, for lists. */
  getFieldTypes(documentType: string): Observable<FieldTypes> {
    return this.ensureCached(documentType, this.fieldTypesCache, () => this.http.getFieldTypes(documentType), 10 * 60 * 1000);
  }

  getFormRuntime(documentType: string): Observable<BaobabDocumentRuntimeDescriptor> {
    return this.ensureCached(documentType, this.runtimeCache, () => this.http.getFormRuntime(documentType), 10 * 60 * 1000);
  }

  getSystemStatus(): Observable<BaobabSystemStatus> {
    if (this.systemStatusCache) return this.systemStatusCache.o;
    const req = this.http.getSystemStatus().pipe(shareReplay(1));
    this.systemStatusCache = {
      o: req,
      t: setTimeout(() => { this.systemStatusCache = undefined; }, 5 * 60 * 1000)
    };
    return req;
  }

  /** Names, labels and apps of the document types the user may see: what menus and home pages need, without fields. */
  getDocumentSummaries(): Observable<BaobabDocumentSummary[]> {
    if (this.summariesCache) return this.summariesCache.o;
    const req = this.http.getDocumentSummaries().pipe(shareReplay(1));
    this.summariesCache = {
      o: req,
      t: setTimeout(() => { this.summariesCache = undefined; }, 5 * 60 * 1000)
    };
    return req;
  }

  /** Status read afresh, shared with later {@link getSystemStatus} callers: for an explicit refresh or a new context. */
  reloadSystemStatus(): Observable<BaobabSystemStatus> {
    if (this.systemStatusCache) clearTimeout(this.systemStatusCache.t);
    this.systemStatusCache = undefined;
    this.forgetSummaries();
    return this.getSystemStatus();
  }

  /** The app list read afresh, shared with later {@link getApps} callers. */
  reloadApps(): Observable<BaobabAppSummary[]> {
    if (this.appsCache) clearTimeout(this.appsCache.t);
    this.appsCache = undefined;
    return this.getApps();
  }

  /** One app's document types: from the full list when it is already loaded, else just that app's. */
  getAppDocumentSummaries(appId: string): Observable<BaobabDocumentSummary[]> {
    if (this.summariesCache) return this.summariesCache.o.pipe(map(all => all.filter(document => document.module === appId)));
    return this.ensureCached(`summaries:${appId}`, this.documentCache, () => this.http.getDocumentSummaries(appId), 5 * 60 * 1000);
  }

  getApps(): Observable<BaobabAppSummary[]> {
    if (this.appsCache) return this.appsCache.o;
    const req = this.http.getApps().pipe(shareReplay(1));
    this.appsCache = {
      o: req,
      t: setTimeout(() => { this.appsCache = undefined; }, 10 * 60 * 1000)
    };
    return req;
  }

  /** Whether the signed-in person may send notifications: asked once, forgotten at sign-out. */
  getNotificationAccess(): Observable<{ can_send: boolean; can_send_external: boolean }> {
    return this.notificationAccess ??= this.http.getNotificationAccess().pipe(shareReplay(1));
  }

  /** An app's web pages and portals, shared by the screens that show them and reused for a minute. */
  getAppPages(appId: string): Observable<BaobabAppPages> {
    return this.ensureCached(`pages:${appId}`, this.documentCache, () => this.http.getAppPages(appId), 60 * 1000);
  }

  /** Titles of linked records, one request per type and set of ids, reused for a minute. */
  getTitles(documentType: string, ids: string[]): Observable<Record<string, string>> {
    const sorted = [...new Set(ids)].sort();
    return this.ensureCached(`titles:${documentType}:${sorted.join(',')}`, this.documentCache, () => this.http.getTitles(documentType, sorted), 60 * 1000);
  }

  /** Silent: used for the titles of linked records, which the user may not be allowed to open. */
  getDocument(documentType: string, name: string): Observable<any> {
    const key = `${documentType}:${name}`;
    return this.ensureCached(key, this.documentCache, () => this.http.getDocument(documentType, name, true), 60 * 1000);
  }

  private ensureCached<T>(
    key: string,
    cache: Map<string, { o: Observable<T>, t: any }>,
    factory: () => Observable<T>,
    ttl: number
  ): Observable<T> {
    const existing = cache.get(key);
    if (existing) {
      return existing.o;
    }
    const req = factory().pipe(shareReplay(1));
    cache.set(key, {
      o: req,
      t: setTimeout(() => cache.delete(key), ttl)
    });
    return req;
  }

  invalidate(documentType: string): void {
    if (this.schemaCache.has(documentType)) clearTimeout(this.schemaCache.get(documentType)!.t);
    this.schemaCache.delete(documentType);

    if (this.authoringCache.has(documentType)) clearTimeout(this.authoringCache.get(documentType)!.t);
    this.authoringCache.delete(documentType);

    if (this.fieldTypesCache.has(documentType)) clearTimeout(this.fieldTypesCache.get(documentType)!.t);
    this.fieldTypesCache.delete(documentType);

    if (this.runtimeCache.has(documentType)) clearTimeout(this.runtimeCache.get(documentType)!.t);
    this.runtimeCache.delete(documentType);

    if (this.systemStatusCache) clearTimeout(this.systemStatusCache.t);
    this.systemStatusCache = undefined;
    this.forgetSummaries();
  }

  /** Forgets everything loaded for the signed-in person, so the next person to sign in on this page loads afresh. */
  clearAll(): void {
    for (const cache of [this.schemaCache, this.authoringCache, this.fieldTypesCache, this.runtimeCache, this.documentCache] as Array<Map<string, { o: Observable<unknown>, t: any }>>) {
      cache.forEach(entry => clearTimeout(entry.t));
      cache.clear();
    }
    if (this.systemStatusCache) clearTimeout(this.systemStatusCache.t);
    if (this.appsCache) clearTimeout(this.appsCache.t);
    this.systemStatusCache = undefined;
    this.appsCache = undefined;
    this.notificationAccess = undefined;
    this.forgetSummaries();
  }

  private forgetSummaries(): void {
    if (this.summariesCache) clearTimeout(this.summariesCache.t);
    this.summariesCache = undefined;
    for (const [key, entry] of this.documentCache) {
      if (key.startsWith('summaries:')) {
        clearTimeout(entry.t);
        this.documentCache.delete(key);
      }
    }
  }
}
