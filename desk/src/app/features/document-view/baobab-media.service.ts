import { Injectable, inject } from '@angular/core';
import { DocumentDefinition } from 'vant-flow';
import { catchError, firstValueFrom, forkJoin, from, map, of, switchMap, type Observable } from 'rxjs';
import type {
  VfMediaHandler,
  VfMediaResolver,
  VfMediaHandlerContext,
  VfMediaHandlerPayload,
  VfStoredMedia
} from 'vant-flow';

import { BaobabHttpService } from '../../data-access/api/baobab-http.service';
import { BaobabStoredMedia } from '../../data-access/models/baobab-api.models';

export interface BaobabMediaBindingOptions {
  documentType: string;
  documentId: string | null;
  attachmentDraftId: string | null;
}

@Injectable({ providedIn: 'root' })
export class BaobabMediaService {
  private readonly http = inject(BaobabHttpService);

  hydrateInitialRecord(
    schema: DocumentDefinition | null,
    record: Record<string, unknown> | null
  ): Observable<Record<string, unknown> | null> {
    if (!schema || !record) {
      return of(record);
    }

    const fields = this.collectFields(schema);
    if (fields.length === 0) {
      return of(record);
    }

    // Attachments are looked up together, in reads of up to 100, never one request per field. A file that is gone or
    // not the person's shows as unavailable on its own field; the rest of the form opens as usual.
    const attachIds = new Map<string, string>();
    for (const field of fields) {
      if (field.fieldtype !== 'Attach') continue;
      const value = record[field.fieldname];
      if (!value || this.isStoredMedia(value)) continue;
      const fileId = this.extractFileId(value);
      if (fileId) attachIds.set(field.fieldname, fileId);
    }
    const ids = [...new Set(attachIds.values())];
    const reads: Array<Observable<{ files: Record<string, BaobabStoredMedia>; missing: string[] }>> = [];
    for (let from = 0; from < ids.length; from += 100) {
      reads.push(this.http.getFiles(ids.slice(from, from + 100)).pipe(
        catchError(() => of({ files: {} as Record<string, BaobabStoredMedia>, missing: ids.slice(from, from + 100) }))));
    }
    const attachments$ = reads.length === 0 ? of({} as Record<string, BaobabStoredMedia>)
      : forkJoin(reads).pipe(map(answers => Object.assign({}, ...answers.map(answer => answer.files)) as Record<string, BaobabStoredMedia>));
    const signatures = fields.filter(field => field.fieldtype === 'Signature').map(field =>
      this.resolveInitialSignatureValue(record[field.fieldname]).pipe(
        catchError(() => of(null)),
        map(value => [field.fieldname, value] as const)));

    return forkJoin([attachments$, signatures.length ? forkJoin(signatures) : of([] as Array<readonly [string, unknown]>)]).pipe(
      map(([files, signed]) => {
        const hydrated = { ...record };
        for (const [fieldname, fileId] of attachIds) {
          const media = files[fileId];
          hydrated[fieldname] = media ? this.toStoredMedia(media)
            : { name: 'File not available', fileId, metadata: { unavailable: true } } satisfies VfStoredMedia;
        }
        for (const [fieldname, value] of signed) hydrated[fieldname] = value;
        return hydrated;
      })
    );
  }

  createMediaHandler(options: BaobabMediaBindingOptions): VfMediaHandler {
    return async (payload: VfMediaHandlerPayload, context: VfMediaHandlerContext) => {
      if (payload.fieldtype !== 'Attach') {
        return payload.dataUrl;
      }

      const fieldMetadata = this.extractFieldMetadata(context);
      const response = await firstValueFrom(
        this.http.uploadFile(payload.file, {
          documentType: options.documentType,
          documentId: options.documentId,
          attachmentDraftId: options.attachmentDraftId,
          isPrivate: fieldMetadata.isPrivate,
          folderPath: fieldMetadata.folderPath,
          storageProvider: fieldMetadata.storageProvider
        })
      );
      return this.toStoredMedia(response);
    };
  }

  createMediaResolver(): VfMediaResolver {
    return media => {
      if (typeof media === 'string') {
        return media;
      }

      if (media.url || media.downloadUrl) {
        return media;
      }

      if (!media.fileId) {
        return media;
      }

      return firstValueFrom(this.http.getFile(media.fileId)).then(response => this.toStoredMedia(response));
    };
  }

  private extractFieldMetadata(context: VfMediaHandlerContext): {
    isPrivate: boolean;
    folderPath: string | null;
    storageProvider: string | null;
  } {
    const baobabConfig = (context.field as { baobab?: Record<string, unknown> }).baobab ?? {};
    const attachConfig = (context.field as { attach_config?: Record<string, unknown> }).attach_config ?? {};
    const formMetadata = (context.formMetadata ?? {}) as Record<string, unknown>;
    return {
      isPrivate: this.booleanValue(
        baobabConfig['is_private'] ?? attachConfig['is_private'] ?? formMetadata['file_upload_private'],
        true
      ),
      folderPath: this.stringValue(
        baobabConfig['folder_path'] ?? attachConfig['folder_path'] ?? formMetadata['file_upload_folder']
      ),
      storageProvider: this.stringValue(
        baobabConfig['storage_provider'] ??
          attachConfig['storage_provider'] ??
          formMetadata['file_upload_storage_provider']
      )
    };
  }

  private toStoredMedia(media: BaobabStoredMedia): VfStoredMedia {
    return {
      name: media.name,
      url: media.url,
      size: media.size,
      type: media.type,
      fileId: media.fileId,
      metadata: media.metadata,
      downloadUrl: media.downloadUrl
    };
  }

  private booleanValue(value: unknown, fallback: boolean): boolean {
    if (typeof value === 'boolean') {
      return value;
    }
    if (typeof value === 'string') {
      return value.toLowerCase() !== 'false';
    }
    return fallback;
  }

  private stringValue(value: unknown): string | null {
    if (typeof value !== 'string') {
      return null;
    }
    const normalized = value.trim();
    return normalized.length > 0 ? normalized : null;
  }

  private resolveInitialSignatureValue(value: unknown): Observable<unknown> {
    if (!value || (typeof value === 'string' && value.startsWith('data:'))) {
      return of(value);
    }
    const fileId = this.extractFileId(value);
    if (!fileId) {
      return of(value);
    }
    return this.http.getFileContent(fileId).pipe(
      switchMap(blob => from(this.blobToDataUrl(blob)))
    );
  }

  private collectFields(schema: DocumentDefinition): Array<{ fieldname: string; fieldtype: string }> {
    const fields: Array<{ fieldname: string; fieldtype: string }> = [];
    // Sections of a form with tabs or steps live in its steps.
    for (const section of [...(schema.sections ?? []), ...(schema.steps ?? []).flatMap(step => step.sections ?? [])]) {
      this.collectColumnFields(section.columns ?? [], fields);
    }
    return fields;
  }

  private collectColumnFields(
    columns: Array<{ fields?: Array<{ fieldname?: string; fieldtype?: string }>; columns?: unknown[] }>,
    sink: Array<{ fieldname: string; fieldtype: string }>
  ): void {
    for (const column of columns) {
      for (const field of column.fields ?? []) {
        if (typeof field.fieldname === 'string' && typeof field.fieldtype === 'string') {
          sink.push({ fieldname: field.fieldname, fieldtype: field.fieldtype });
        }
      }
      if (Array.isArray(column.columns)) {
        this.collectColumnFields(
          column.columns as Array<{ fields?: Array<{ fieldname?: string; fieldtype?: string }>; columns?: unknown[] }>,
          sink
        );
      }
    }
  }

  private isStoredMedia(value: unknown): value is VfStoredMedia {
    return typeof value === 'object' && value !== null && 'fileId' in value;
  }

  private extractFileId(value: unknown): string | null {
    if (!value) {
      return null;
    }
    if (typeof value === 'object' && value !== null) {
      const candidate = (value as Record<string, unknown>)['fileId'] ?? (value as Record<string, unknown>)['url'];
      return this.extractFileId(candidate);
    }
    if (typeof value !== 'string') {
      return null;
    }
    const match = value.match(/\/api\/core\/files\/([0-9a-fA-F-]{36})\//);
    return match?.[1] ?? null;
  }

  private blobToDataUrl(blob: Blob): Promise<string> {
    return new Promise((resolve, reject) => {
      const reader = new FileReader();
      reader.onload = () => resolve(String(reader.result ?? ''));
      reader.onerror = () => reject(reader.error ?? new Error('Failed to read blob'));
      reader.readAsDataURL(blob);
    });
  }
}
