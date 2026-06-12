import { Injectable, inject } from '@angular/core';
import { firstValueFrom } from 'rxjs';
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
}
