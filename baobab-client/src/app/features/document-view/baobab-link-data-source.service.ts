import { Injectable, NgZone, inject } from '@angular/core';
import { firstValueFrom } from 'rxjs';
import { VfLinkDataSource, VfLinkDataSourceRequest } from 'vant-flow';

import { BaobabHttpService } from '../../data-access/api/baobab-http.service';
import { SchemaCacheService } from '../../data-access/cache/schema-cache.service';
import { BaobabDocument } from '../../data-access/models/baobab-api.models';

interface LinkOptionRecord {
  id: string;
  name: string;
  title: string;
  description: string;
  _baobab_name: string;
  _baobab_doctype: string;
}

@Injectable({ providedIn: 'root' })
export class BaobabLinkDataSourceService {
  private readonly http = inject(BaobabHttpService);
  private readonly schemaCache = inject(SchemaCacheService);
  private readonly zone = inject(NgZone);

  readonly dataSource: VfLinkDataSource = request => this.load(request);

  private async load(request: VfLinkDataSourceRequest): Promise<LinkOptionRecord[]> {
    const endpoint = this.resolveEndpointDataSource(request);
    if (endpoint) {
      return this.loadEndpointOptions(request, endpoint);
    }

    const doctype = this.resolveDocumentType(request);
    if (doctype) {
      return this.loadDocumentOptions(request, doctype);
    }

    return [];
  }

  private async loadDocumentOptions(
    request: VfLinkDataSourceRequest,
    doctype: string
  ): Promise<LinkOptionRecord[]> {
    const [schema, rows] = await Promise.all([
      firstValueFrom(this.schemaCache.getSchema(doctype)),
      firstValueFrom(this.http.getListPage(doctype, 50, 0))
    ]);

    const query = (request.query ?? '').trim().toLowerCase();
    const titleFields = schema.fields
      .filter(field => field.in_list_view || ['label', 'title', 'name', 'subject'].includes(field.fieldname))
      .map(field => field.fieldname);

    return this.zone.run(() =>
      rows
        .filter(row => this.matchesQuery(row, query))
        .map(row => this.toOption(row, titleFields, doctype))
        .filter(option => option.id.length > 0)
        .slice(0, 20)
    );
  }

  private async loadEndpointOptions(
    request: VfLinkDataSourceRequest,
    endpoint: string
  ): Promise<LinkOptionRecord[]> {
    const response = await firstValueFrom(
      this.http.getLookupOptions(
        endpoint,
        (request.query ?? '').trim(),
        request.config?.page_size ?? 20,
        this.normalizeFilters(request.filters)
      )
    );
    const items = Array.isArray(response?.items) ? response.items : [];

    return items.map(item => ({
      id: String(item[request.config?.mapping?.id ?? 'id'] ?? item['id'] ?? ''),
      name: String(item[request.config?.mapping?.id ?? 'id'] ?? item['id'] ?? ''),
      title: String(item[request.config?.mapping?.title ?? 'title'] ?? item['title'] ?? ''),
      description: String(item[request.config?.mapping?.description ?? 'description'] ?? item['description'] ?? ''),
      _baobab_name: String(item[request.config?.mapping?.id ?? 'id'] ?? item['id'] ?? ''),
      _baobab_doctype: typeof request.field.options === 'string' ? request.field.options.trim() : ''
    }));
  }

  private resolveDocumentType(request: VfLinkDataSourceRequest): string | null {
    if (
      ['Link', 'Url'].includes(request.field.fieldtype) &&
      typeof request.field.options === 'string' &&
      request.field.options.trim()
    ) {
      return request.field.options.trim();
    }

    const dataSource = request.config?.data_source;
    if (!dataSource?.startsWith('baobab://document/')) {
      return null;
    }

    return decodeURIComponent(dataSource.replace('baobab://document/', '').trim());
  }

  private resolveEndpointDataSource(request: VfLinkDataSourceRequest): string | null {
    const dataSource = request.config?.data_source?.trim();
    if (!dataSource || dataSource.startsWith('baobab://document/')) {
      return null;
    }
    if (!dataSource.startsWith('/api/')) {
      return null;
    }
    return dataSource;
  }

  private matchesQuery(row: BaobabDocument, query: string): boolean {
    if (!query) {
      return true;
    }

    return Object.values(row).some(value => String(value ?? '').toLowerCase().includes(query));
  }

  private toOption(row: BaobabDocument, titleFields: string[], doctype: string): LinkOptionRecord {
    const id = String(row['id'] ?? row['name'] ?? '');
    const name = String(row['name'] ?? row['id'] ?? '');
    const primaryFields = ['name', ...titleFields];
    const title = this.pickFirstValue(row, primaryFields) ?? id;
    const description = this.pickFirstValue(
      row,
      ['status', 'description', 'label', ...titleFields].filter(field => !primaryFields.includes(field))
    ) ?? '';

    return {
      id,
      name,
      title,
      description,
      _baobab_name: name,
      _baobab_doctype: doctype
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

  private normalizeFilters(filters: VfLinkDataSourceRequest['filters'] | undefined): Record<string, string | number> {
    if (!filters) {
      return {};
    }

    const normalized: Record<string, string | number> = {};
    for (const [key, value] of Object.entries(filters)) {
      if (typeof value === 'string' || typeof value === 'number') {
        normalized[key] = value;
      }
    }
    return normalized;
  }
}
