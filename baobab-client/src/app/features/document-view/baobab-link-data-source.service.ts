import { Injectable, NgZone, inject } from '@angular/core';
import { firstValueFrom } from 'rxjs';
import { VfLinkDataSource, VfLinkDataSourceRequest } from 'vant-flow';

import { BaobabHttpService } from '../../data-access/api/baobab-http.service';
import { SchemaCacheService } from '../../data-access/cache/schema-cache.service';
import { BaobabDocument } from '../../data-access/models/baobab-api.models';

interface LinkOptionRecord {
  id: string;
  title: string;
  description: string;
}

@Injectable({ providedIn: 'root' })
export class BaobabLinkDataSourceService {
  private readonly http = inject(BaobabHttpService);
  private readonly schemaCache = inject(SchemaCacheService);
  private readonly zone = inject(NgZone);

  readonly dataSource: VfLinkDataSource = request => this.load(request);

  private async load(request: VfLinkDataSourceRequest): Promise<LinkOptionRecord[]> {
    const doctype = this.resolveDocumentType(request);
    if (!doctype) {
      return [];
    }

    const [schema, rows] = await Promise.all([
      firstValueFrom(this.schemaCache.getSchema(doctype)),
      firstValueFrom(this.http.getListPage(doctype, 20, 0, { q: request.query, limit: 20 }))
    ]);

    const query = request.query.trim().toLowerCase();
    const titleFields = schema.fields
      .filter(field => field.in_list_view || ['label', 'title', 'name', 'subject'].includes(field.fieldname))
      .map(field => field.fieldname);

    return this.zone.run(() =>
      rows
        .filter(row => this.matchesQuery(row, query))
        .map(row => this.toOption(row, titleFields))
        .filter(option => option.id.length > 0)
        .slice(0, 20)
    );
  }

  private resolveDocumentType(request: VfLinkDataSourceRequest): string | null {
    if (request.field.fieldtype === 'Link' && typeof request.field.options === 'string' && request.field.options.trim()) {
      return request.field.options.trim();
    }

    const dataSource = request.config?.data_source;
    if (!dataSource?.startsWith('baobab://document/')) {
      return null;
    }

    return decodeURIComponent(dataSource.replace('baobab://document/', '').trim());
  }

  private matchesQuery(row: BaobabDocument, query: string): boolean {
    if (!query) {
      return true;
    }

    return Object.values(row).some(value => String(value ?? '').toLowerCase().includes(query));
  }

  private toOption(row: BaobabDocument, titleFields: string[]): LinkOptionRecord {
    const id = String(row['id'] ?? row['name'] ?? '');
    const primaryFields = ['name', ...titleFields];
    const title = this.pickFirstValue(row, primaryFields) ?? id;
    const description = this.pickFirstValue(
      row,
      ['status', 'description', 'label', ...titleFields].filter(field => !primaryFields.includes(field))
    ) ?? '';

    return {
      id,
      title,
      description
    };
  }

  private pickFirstValue(row: BaobabDocument, fields: string[]): string | null {
    for (const field of fields) {
      const value = row[field];
      if (value !== null && value !== undefined && String(value).trim()) {
        return String(value);
      }
    }

    return null;
  }
}
