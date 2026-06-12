import { Injectable, inject } from '@angular/core';
import { Observable, shareReplay } from 'rxjs';

import { BaobabHttpService } from '../api/baobab-http.service';
import {
  BaobabDocumentRuntimeDescriptor,
  BaobabDocTypeAuthoringRecord,
  BaobabResourceDefinition
} from '../models/baobab-api.models';

@Injectable({ providedIn: 'root' })
export class SchemaCacheService {
  private readonly http = inject(BaobabHttpService);
  private readonly schemaCache = new Map<string, Observable<BaobabResourceDefinition>>();
  private readonly authoringCache = new Map<string, Observable<BaobabDocTypeAuthoringRecord>>();
  private readonly runtimeCache = new Map<string, Observable<BaobabDocumentRuntimeDescriptor>>();

  getSchema(doctype: string): Observable<BaobabResourceDefinition> {
    const existing = this.schemaCache.get(doctype);
    if (existing) {
      return existing;
    }

    const request = this.http.getSchema(doctype).pipe(shareReplay(1));
    this.schemaCache.set(doctype, request);
    return request;
  }

  getAuthoring(doctype: string): Observable<BaobabDocTypeAuthoringRecord> {
    const existing = this.authoringCache.get(doctype);
    if (existing) {
      return existing;
    }

    const request = this.http.getAuthoring(doctype).pipe(shareReplay(1));
    this.authoringCache.set(doctype, request);
    return request;
  }

  getFormRuntime(doctype: string): Observable<BaobabDocumentRuntimeDescriptor> {
    const existing = this.runtimeCache.get(doctype);
    if (existing) {
      return existing;
    }

    const request = this.http.getFormRuntime(doctype).pipe(shareReplay(1));
    this.runtimeCache.set(doctype, request);
    return request;
  }

  invalidate(doctype: string): void {
    this.schemaCache.delete(doctype);
    this.authoringCache.delete(doctype);
    this.runtimeCache.delete(doctype);
  }
}
