import { Injectable, inject } from '@angular/core';
import { Observable, shareReplay } from 'rxjs';

import { BaobabHttpService } from '../api/baobab-http.service';
import {
  BaobabDocumentRuntimeDescriptor,
  BaobabDocTypeAuthoringRecord,
  BaobabResourceDefinition,
  BaobabSystemStatus,
  BaobabAppSummary
} from '../models/baobab-api.models';

@Injectable({ providedIn: 'root' })
export class SchemaCacheService {
  private readonly http = inject(BaobabHttpService);
  private readonly schemaCache = new Map<string, { o: Observable<BaobabResourceDefinition>, t: any }>();
  private readonly authoringCache = new Map<string, { o: Observable<BaobabDocTypeAuthoringRecord>, t: any }>();
  private readonly runtimeCache = new Map<string, { o: Observable<BaobabDocumentRuntimeDescriptor>, t: any }>();
  private readonly documentCache = new Map<string, { o: Observable<any>, t: any }>();

  private systemStatusCache?: { o: Observable<BaobabSystemStatus>, t: any };
  private appsCache?: { o: Observable<BaobabAppSummary[]>, t: any };

  getSchema(doctype: string): Observable<BaobabResourceDefinition> {
    return this.ensureCached(doctype, this.schemaCache, () => this.http.getSchema(doctype), 10 * 60 * 1000);
  }

  getAuthoring(doctype: string): Observable<BaobabDocTypeAuthoringRecord> {
    return this.ensureCached(doctype, this.authoringCache, () => this.http.getAuthoring(doctype), 10 * 60 * 1000);
  }

  getFormRuntime(doctype: string): Observable<BaobabDocumentRuntimeDescriptor> {
    return this.ensureCached(doctype, this.runtimeCache, () => this.http.getFormRuntime(doctype), 10 * 60 * 1000);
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

  getApps(): Observable<BaobabAppSummary[]> {
    if (this.appsCache) return this.appsCache.o;
    const req = this.http.getApps().pipe(shareReplay(1));
    this.appsCache = {
      o: req,
      t: setTimeout(() => { this.appsCache = undefined; }, 10 * 60 * 1000)
    };
    return req;
  }

  getDocument(doctype: string, name: string): Observable<any> {
    const key = `${doctype}:${name}`;
    return this.ensureCached(key, this.documentCache, () => this.http.getDocument(doctype, name), 60 * 1000);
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

  invalidate(doctype: string): void {
    if (this.schemaCache.has(doctype)) clearTimeout(this.schemaCache.get(doctype)!.t);
    this.schemaCache.delete(doctype);

    if (this.authoringCache.has(doctype)) clearTimeout(this.authoringCache.get(doctype)!.t);
    this.authoringCache.delete(doctype);

    if (this.runtimeCache.has(doctype)) clearTimeout(this.runtimeCache.get(doctype)!.t);
    this.runtimeCache.delete(doctype);

    if (this.systemStatusCache) clearTimeout(this.systemStatusCache.t);
    this.systemStatusCache = undefined;
  }
}
