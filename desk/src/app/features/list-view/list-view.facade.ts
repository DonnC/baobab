import { isDynamicLink } from '../../utils/helpers/vant-schema-runtime.helper';
import { Injectable, inject } from '@angular/core';
import { Observable, catchError, combineLatest, forkJoin, map, of, switchMap } from 'rxjs';

import { BaobabHttpService } from '../../data-access/api/baobab-http.service';
import { SchemaCacheService } from '../../data-access/cache/schema-cache.service';
import {
  BaobabDocumentAuthoringRecord,
  BaobabDocument,
  BaobabResourceDefinition
} from '../../data-access/models/baobab-api.models';
import { ListViewColumn, buildListColumns } from '../../utils/helpers/list-view.helper';
import { ListFilter, ListOrder, toServerFilters, withSearch } from '../../utils/helpers/list-filter.helper';

export interface ListViewVm {
  documentType: string;
  schema: BaobabResourceDefinition;
  columns: ListViewColumn[];
  rows: BaobabDocument[];
  /** Records matching the filters across every page, or null when the storage cannot count them. */
  total: number | null;
  /** The server refused the filters or sort, with its reason. */
  error: string | null;
  page: number;
  pageSize: number;
  hasNextPage: boolean;
  hasPreviousPage: boolean;
}

@Injectable({ providedIn: 'root' })
export class ListViewFacade {
  private readonly http = inject(BaobabHttpService);
  private readonly cache = inject(SchemaCacheService);

  load(
    documentType: string,
    page: number,
    pageSize: number,
    filters: ListFilter[] = [],
    order: ListOrder | null = null,
    search = ''
  ): Observable<ListViewVm> {
    return combineLatest({
      schema: this.cache.getSchema(documentType, true),
      authoring: this.cache.getAuthoring(documentType, true).pipe(catchError(() => of(null)))
    }).pipe(
      switchMap(({ schema, authoring }) => this.http.getListResult(documentType, {
        limit: pageSize,
        offset: page * pageSize,
        filters: toServerFilters(withSearch(schema, filters, search)),
        orderBy: order?.field ?? null,
        order: order?.direction
      }).pipe(
        map(result => ({ schema, authoring, result: { ...result, error: null as string | null } })),
        catchError((error: { error?: { message?: string } }) => of({
          schema,
          authoring,
          result: { rows: [] as BaobabDocument[], total: null, error: error?.error?.message ?? 'The list could not be loaded.' }
        }))
      )),
      switchMap(({ schema, authoring, result }) => {
        const { rows, total, error } = result;
        const mergedSchema = this.mergeSchemaWithAuthoring(schema, authoring);
        return this.hydrateRows(documentType, mergedSchema, rows).pipe(
          map(hydratedRows => ({
            documentType,
            schema: mergedSchema,
            columns: buildListColumns(mergedSchema),
            rows: hydratedRows,
            total,
            error,
            page,
            pageSize,
            hasNextPage: total === null ? rows.length === pageSize : (page + 1) * pageSize < total,
            hasPreviousPage: page > 0
          }))
        );
      })
    );
  }

  private mergeSchemaWithAuthoring(
    schema: BaobabResourceDefinition,
    authoring: BaobabDocumentAuthoringRecord | null
  ): BaobabResourceDefinition {
    if (!authoring?.extracted_schema?.fields?.length) {
      return schema;
    }

    const fieldTypes = new Map(
      authoring.extracted_schema.fields.map(field => [field.fieldname, field])
    );

    return {
      ...schema,
      fields: schema.fields.map(field => {
        const authoredField = fieldTypes.get(field.fieldname);
        if (!authoredField) {
          return field;
        }

        return {
          ...field,
          // Polymorphic form links have per-row targets, not a fixed lookup/filter document.
          fieldtype: isDynamicLink(authoredField.options) ? 'data' : authoredField.fieldtype,
          in_list_view: authoredField.in_list_view ?? field.in_list_view,
          options: isDynamicLink(authoredField.options) ? undefined : authoredField.options ?? field.options
        };
      })
    };
  }

  private hydrateRows(
    _documentType: string,
    schema: BaobabResourceDefinition,
    rows: BaobabDocument[]
  ): Observable<BaobabDocument[]> {
    if (rows.length === 0) {
      return of(rows);
    }

    return this.hydrateLinkedDisplayRows(schema, rows).pipe(
      map(displayRows =>
        rows.map((row, index) => {
          const display = (displayRows[index]['__display'] as Record<string, string> | undefined) ?? {};
          return Object.keys(display).length > 0
            ? { ...row, __display: display }
            : row;
        })
      )
    );
  }

  private hydrateLinkedDisplayRows(
    schema: BaobabResourceDefinition,
    rows: BaobabDocument[]
  ): Observable<BaobabDocument[]> {
    const linkFields = schema.fields.filter(field =>
      field.fieldtype?.trim().toLowerCase() === 'link' && !!field.options
    );
    if (linkFields.length === 0) {
      return of(rows);
    }

    const lookups = linkFields.flatMap(field => {
      const targetDocumentType = field.options?.trim();
      if (!targetDocumentType) {
        return [];
      }

      const uniqueNames = [...new Set(
        rows
          .map(row => row[field.fieldname])
          .filter((value): value is string => typeof value === 'string' && value.trim().length > 0)
      )];

      return uniqueNames.map(name => ({ fieldname: field.fieldname, targetDocumentType, name }));
    });

    if (lookups.length === 0) {
      return of(rows);
    }

    return forkJoin(
      lookups.map(lookup =>
        // A linked record the user may not open shows as stored; the other links still get their titles.
        this.cache.getSchema(lookup.targetDocumentType, true).pipe(
          switchMap(targetSchema => this.cache.getDocument(lookup.targetDocumentType, lookup.name).pipe(
            map(targetDocument => this.resolveLinkedDisplayValue(targetSchema, targetDocument, lookup.name))
          )),
          catchError(() => of(lookup.name)),
          map(display => ({ ...lookup, display }))
        )
      )
    ).pipe(
      map(resolved => {
        const displayMap = new Map(
          resolved.map(entry => [`${entry.fieldname}:${entry.name}`, entry.display] as const)
        );
        return rows.map(row => {
          const displayEntries = Object.fromEntries(
            linkFields.flatMap(field => {
              const raw = row[field.fieldname];
              if (typeof raw !== 'string' || !raw.trim()) {
                return [];
              }
              const display = displayMap.get(`${field.fieldname}:${raw}`);
              return display ? [[field.fieldname, display]] : [];
            })
          );

          return Object.keys(displayEntries).length > 0
            ? { ...row, __display: displayEntries }
            : row;
        });
      }),
      catchError(() => of(rows))
    );
  }

  private resolveLinkedDisplayValue(
    schema: BaobabResourceDefinition,
    document: BaobabDocument | null,
    fallbackName: string
  ): string {
    if (!document) {
      return fallbackName;
    }

    const autoname = schema.autoname?.trim() ?? '';
    if (autoname.startsWith('field:')) {
      const fieldname = autoname.slice('field:'.length).trim();
      const value = document[fieldname];
      if (typeof value === 'string' && value.trim().length > 0) {
        return value;
      }
    }

    const humanFields = ['title', 'subject', 'display_name', 'project_name', 'name'];
    for (const fieldname of humanFields) {
      const value = document[fieldname];
      if (typeof value === 'string' && value.trim().length > 0) {
        return value;
      }
    }

    return fallbackName;
  }
}
