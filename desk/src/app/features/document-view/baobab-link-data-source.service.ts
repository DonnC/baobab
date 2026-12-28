import { Injectable, inject } from '@angular/core';
import { firstValueFrom } from 'rxjs';
import { VfLinkDataSource, VfLinkDataSourceRequest } from 'vant-flow';

import { BaobabHttpService } from '../../data-access/api/baobab-http.service';
import { SchemaCacheService } from '../../data-access/cache/schema-cache.service';
import { BaobabDocument, BaobabResourceDefinition } from '../../data-access/models/baobab-api.models';
import { fieldKind } from '../../utils/helpers/list-filter.helper';
import { FETCH_FIELDS } from '../../utils/helpers/vant-schema-runtime.helper';

const OPTION_LIMIT = 20;
/** Text fields searched besides the name; each makes the search slower, so a few are enough. */
const SEARCHED_TITLE_FIELDS = 3;
const RECORD_ID = /^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i;
const TITLE_FIELDNAMES = ['display_name', 'label', 'title', 'name', 'subject'];
/** Labels that make a text field the record's title, as on the server (RecordTitle). */
const TITLE_LABELS = ['title', 'name', 'display name', 'full name', 'subject', 'label', 'description'];

interface LinkOptionRecord {
  id: string;
  name: string;
  title: string;
  description: string;
  _baobab_name: string;
  _baobab_document_type: string;
  /** The whole record, for fields that fill from this link. */
  record?: BaobabDocument;
}

@Injectable({ providedIn: 'root' })
export class BaobabLinkDataSourceService {
  private readonly http = inject(BaobabHttpService);
  private readonly schemaCache = inject(SchemaCacheService);

  readonly dataSource: VfLinkDataSource = request => this.load(request);
  /** Per document type, the fields that name its records (set when its options load). */
  private readonly namingFields = new Map<string, string[]>();

  /** Records whose name or title contains `query`, with the title people know them by when it is not the name. */
  async findRecords(documentType: string, query: string, limit: number): Promise<Array<{ id: string; name: string; title: string }>> {
    const schema = await firstValueFrom(this.schemaCache.getSchema(documentType, true)).catch(() => null);
    if (!schema) return [];
    const rows = query.trim() ? await this.search(documentType, schema, query.trim(), []) : await this.page(documentType, []);
    const titles = schema.fields.filter(field => fieldKind(field.fieldtype) === 'text' && this.titleFields(schema).includes(field.fieldname))
      .map(field => field.fieldname);
    return rows.filter(row => row['id']).slice(0, limit).map(row => ({
      id: String(row['id']), name: String(row['name'] ?? row['id']), title: this.pickFirstValue(row, titles) ?? ''
    }));
  }

  private async load(request: VfLinkDataSourceRequest): Promise<LinkOptionRecord[]> {
    const endpoint = this.resolveEndpointDataSource(request);
    if (endpoint) {
      return this.loadEndpointOptions(request, endpoint);
    }

    const documentType = this.resolveDocumentType(request);
    if (documentType) {
      return this.loadDocumentOptions(request, documentType);
    }

    return [];
  }

  private async loadDocumentOptions(
    request: VfLinkDataSourceRequest,
    documentType: string
  ): Promise<LinkOptionRecord[]> {
    const schema = await firstValueFrom(this.schemaCache.getSchema(documentType, true)).catch(() => null);
    if (!schema) return [];
    const query = (request.query ?? '').trim();
    const narrowing = Object.entries(this.normalizeFilters(request.filters))
      .map(([field, value]): [string, string, string] => [field, '=', String(value)]);
    const fields = this.optionFields(schema, request);
    const rows = query ? await this.search(documentType, schema, query, narrowing, fields) : await this.page(documentType, narrowing, undefined, fields);
    const titleFields = this.titleFields(schema);
    this.namingFields.set(documentType, schema.fields.filter(field => this.namesRecord(schema, field)).map(field => field.fieldname));

    const options = rows
      .map(row => this.toOption(row, titleFields, documentType))
      .filter(option => option.id.length > 0)
      .slice(0, OPTION_LIMIT);
    return schema.tree ? this.withPaths(documentType, options) : options;
  }

  /** In a tree, each option says where it sits ("Holdings › Bank"), from one request for all of them. */
  private async withPaths(documentType: string, options: LinkOptionRecord[]): Promise<LinkOptionRecord[]> {
    if (!options.length) return options;
    const paths = await firstValueFrom(this.http.getTreePaths(documentType, options.map(option => option.name)))
      .catch(() => ({} as Record<string, Array<{ title?: string; name: string }>>));
    return options.map(option => {
      const above = paths[option.name] ?? [];
      return above.length ? { ...option, description: above.map(node => node.title || node.name).join(' › ') } : option;
    });
  }

  /**
   * The fields an option needs: its id and name, its title fields, and the fields this form copies from the chosen
   * record (noted on the Link by Desk). Undefined, for whole records, when one of them is not a stored column.
   */
  private optionFields(schema: BaobabResourceDefinition, request: VfLinkDataSourceRequest): string[] | undefined {
    const copied = ((request.config ?? {}) as unknown as Record<string, unknown>)[FETCH_FIELDS];
    const wanted = [...new Set(['id', 'name', 'modified_at', ...this.titleFields(schema), ...(Array.isArray(copied) ? copied.map(String) : [])])];
    const stored = new Map(schema.fields.map(field => [field.fieldname, field]));
    const system = new Set(['id', 'name', 'modified_at', 'created_at', 'owner']);
    const narrow = wanted.every(name => system.has(name) || ['physical', 'system'].includes(String(stored.get(name)?.storage ?? ''))
      || String(stored.get(name)?.fieldtype ?? '').toLowerCase() === 'link');
    return narrow && wanted.length <= 32 ? wanted : undefined;
  }

  /** The fields an option shows as its title: list-view fields and the usual title names, in form order. */
  private titleFields(schema: BaobabResourceDefinition): string[] {
    return schema.fields
      .filter(field => field.in_list_view || TITLE_FIELDNAMES.includes(field.fieldname) || this.namesRecord(schema, field))
      .map(field => field.fieldname);
  }

  /** The server's rule for what names a record: the naming field, or a text field labelled Name, Title and the like. */
  private namesRecord(schema: BaobabResourceDefinition, field: { fieldname: string; label?: string | null; fieldtype?: string | null }): boolean {
    const autoname = String((schema as { autoname?: string | null }).autoname ?? '').trim();
    if (autoname.startsWith('field:') && autoname.slice(6).trim() === field.fieldname) return true;
    return fieldKind(field.fieldtype ?? '') === 'text' && TITLE_LABELS.includes(String(field.label ?? '').trim().toLowerCase());
  }

  /**
   * Searches every record on the server, not just a first page: the record whose id or name is the query
   * (how a saved link finds its title), then records whose name or a shown text title contains it, ignoring case.
   */
  private async search(
    documentType: string,
    schema: BaobabResourceDefinition,
    query: string,
    narrowing: Array<[string, string, string]>,
    fields?: string[]
  ): Promise<BaobabDocument[]> {
    const textTitles = schema.fields
      .filter(field => field.fieldname !== 'name' && fieldKind(field.fieldtype) === 'text'
        && this.titleFields(schema).includes(field.fieldname))
      .slice(0, SEARCHED_TITLE_FIELDS)
      .map(field => field.fieldname);
    const byKey = /\s/.test(query) ? Promise.resolve(null)
      : firstValueFrom(this.http.getDocument(documentType, query, true)).catch(() => null);
    // A saved link asks by id, which no title contains.
    if (RECORD_ID.test(query)) {
      const saved = await byKey;
      return saved ? [saved] : [];
    }
    const [exact, matches] = await Promise.all([
      byKey, this.page(documentType, narrowing, { text: query, fields: ['name', ...textTitles] }, fields)
    ]);
    const seen = new Set<string>();
    return [...(exact ? [exact] : []), ...matches].filter(row => {
      const key = String(row['id'] ?? row['name'] ?? '');
      if (!key || seen.has(key)) return false;
      seen.add(key);
      return true;
    });
  }

  private async page(documentType: string, filters: Array<[string, string, string]>,
    search?: { text: string; fields: string[] }, fields?: string[]): Promise<BaobabDocument[]> {
    const request = { limit: OPTION_LIMIT, offset: 0, filters, search, count: false };
    try {
      return (await firstValueFrom(this.http.getListResult(documentType, fields ? { ...request, fields } : request))).rows;
    } catch (error) {
      // Only a field the server cannot narrow (400) is asked for again as whole records.
      if (!fields || (error as { status?: number })?.status !== 400) return [];
      try {
        return (await firstValueFrom(this.http.getListResult(documentType, request))).rows;
      } catch {
        return [];
      }
    }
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
      _baobab_document_type: typeof request.field.options === 'string' ? request.field.options.trim() : ''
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

  private toOption(row: BaobabDocument, titleFields: string[], documentType: string): LinkOptionRecord {
    const id = String(row['id'] ?? row['name'] ?? '');
    const name = String(row['name'] ?? row['id'] ?? '');
    // A person's or record's own title field (Display Name, Title, ...) before its id, then any other shown field.
    const named = [...TITLE_FIELDNAMES.filter(field => field !== 'name' && titleFields.includes(field)),
      ...(this.namingFields.get(documentType) ?? []).filter(field => titleFields.includes(field))];
    const primaryFields = [...named, 'name', ...titleFields.filter(field => !named.includes(field))];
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
      _baobab_document_type: documentType,
      record: row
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
