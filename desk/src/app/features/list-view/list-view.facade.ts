import { isDynamicLink } from '../../utils/helpers/vant-schema-runtime.helper';
import { Injectable, inject } from '@angular/core';
import { Observable, catchError, combineLatest, forkJoin, map, of, switchMap, throwError } from 'rxjs';

import { BaobabHttpService, BaobabListRequest } from '../../data-access/api/baobab-http.service';
import { SchemaCacheService } from '../../data-access/cache/schema-cache.service';
import {
  BaobabDocument,
  BaobabResourceDefinition,
  FieldTypes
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
  /** When more match than the server counts: at least this many, shown as "1,000+". */
  atLeast: number | null;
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
  /** The last total, kept while only the page changes so paging does not count again. */
  private counted: { key: string; total: number | null; atLeast: number | null } | null = null;
  /**
   * Cursors of the pages reached one step at a time, for the current list: moving on to the next page seeks to it, so
   * page 5,000 of a million records costs what page 2 does. A page opened directly (a link, a jump) uses its offset.
   */
  private cursors: { key: string; byPage: Map<number, string> } | null = null;

  load(
    documentType: string,
    page: number,
    pageSize: number,
    filters: ListFilter[] = [],
    order: ListOrder | null = null,
    search = '',
    chosenColumns: string[] | null = null
  ): Observable<ListViewVm> {
    return combineLatest({
      schema: this.cache.getSchema(documentType, true),
      authoring: this.cache.getFieldTypes(documentType).pipe(catchError(() => of(null)))
    }).pipe(
      switchMap(({ schema, authoring }) => {
        const request: BaobabListRequest = {
          limit: pageSize,
          offset: page * pageSize,
          filters: toServerFilters(withSearch(schema, filters, search)),
          orderBy: order?.field ?? null,
          order: order?.direction
        };
        const key = JSON.stringify([documentType, request.filters]);
        const known = page > 0 && this.counted?.key === key ? this.counted : null;
        if (known) request.count = false;
        const pagesKey = JSON.stringify([documentType, request.filters, request.orderBy, request.order, pageSize]);
        if (this.cursors?.key !== pagesKey) this.cursors = { key: pagesKey, byPage: new Map() };
        const cursors = this.cursors;
        const after = page > 0 ? cursors.byPage.get(page) : undefined;
        if (after) request.after = after;
        const fields = listFields(this.mergeSchemaWithAuthoring(schema, authoring), chosenColumns, order);
        // A narrowed page, or the whole rows when the server cannot narrow this document's list.
        const page$ = fields
          // Only a field the server cannot narrow (400) reads whole rows; a refusal or failure is not retried wider.
          ? this.http.getListResult(documentType, { ...request, fields }).pipe(catchError((error: { status?: number }) =>
              error?.status === 400 ? this.http.getListResult(documentType, request) : throwError(() => error)))
          : this.http.getListResult(documentType, request);
        return page$.pipe(
        map(result => {
          if (result.next) cursors.byPage.set(page + 1, result.next);
          const counted = known ?? { key, total: result.total, atLeast: result.atLeast ?? null };
          this.counted = counted;
          return { schema, authoring, result: { ...result, total: counted.total, atLeast: counted.atLeast, error: null as string | null } };
        }),
        catchError((error: { error?: { detail?: string } }) => of({
          schema,
          authoring,
          result: { rows: [] as BaobabDocument[], total: null, atLeast: null as number | null, error: error?.error?.detail ?? 'The list could not be loaded.' }
        })));
      }),
      switchMap(({ schema, authoring, result }) => {
        const { rows, total, atLeast, error } = result;
        const mergedSchema = this.mergeSchemaWithAuthoring(schema, authoring);
        return this.hydrateRows(documentType, mergedSchema, rows, shownColumns(mergedSchema, chosenColumns)).pipe(
          map(hydratedRows => ({
            documentType,
            schema: mergedSchema,
            columns: buildListColumns(mergedSchema),
            rows: hydratedRows,
            total,
            atLeast,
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

  /** The definition with each field shown as the form shows it: Check, Attach, a per-record link... */
  private mergeSchemaWithAuthoring(
    schema: BaobabResourceDefinition,
    shown: FieldTypes | null
  ): BaobabResourceDefinition {
    if (!shown || Object.keys(shown).length === 0) {
      return schema;
    }
    return {
      ...schema,
      fields: schema.fields.map(field => {
        const authored = shown[field.fieldname];
        if (!authored) {
          return field;
        }
        // Polymorphic form links have per-row targets, not a fixed lookup/filter document.
        const dynamic = isDynamicLink(authored.options);
        return {
          ...field,
          fieldtype: dynamic ? 'data' : authored.fieldtype,
          options: dynamic ? undefined : authored.options ?? field.options
        };
      })
    };
  }

  private hydrateRows(
    _documentType: string,
    schema: BaobabResourceDefinition,
    rows: BaobabDocument[],
    shown: Set<string>
  ): Observable<BaobabDocument[]> {
    if (rows.length === 0) {
      return of(rows);
    }

    return this.hydrateLinkedDisplayRows(schema, rows, shown).pipe(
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
    rows: BaobabDocument[],
    shown: Set<string>
  ): Observable<BaobabDocument[]> {
    // Only the link columns on screen get titles.
    const linkFields = schema.fields.filter(field => shown.has(field.fieldname) &&
      field.fieldtype?.trim().toLowerCase() === 'link' && !!field.options && !isDynamicLink(field.options)
    );
    if (linkFields.length === 0) {
      return of(rows);
    }

    // One titles request per linked document type, for the ids on this page: no whole records.
    const idsByType = new Map<string, Set<string>>();
    for (const field of linkFields) {
      const target = field.options!.trim();
      for (const row of rows) {
        const value = row[field.fieldname];
        if (typeof value === 'string' && value.trim()) {
          idsByType.set(target, (idsByType.get(target) ?? new Set()).add(value));
        }
      }
    }
    if (idsByType.size === 0) {
      return of(rows);
    }

    return forkJoin(
      [...idsByType].map(([target, ids]) =>
        // Links the user may not open show as stored; the other types still get their titles.
        this.cache.getTitles(target, [...ids].slice(0, 100)).pipe(
          catchError(() => of({} as Record<string, string>)),
          map(titles => [target, titles] as const)
        )
      )
    ).pipe(
      map(resolved => {
        const titlesByType = new Map(resolved);
        return rows.map(row => {
          const displayEntries = Object.fromEntries(
            linkFields.flatMap(field => {
              const raw = row[field.fieldname];
              if (typeof raw !== 'string' || !raw.trim()) {
                return [];
              }
              const display = titlesByType.get(field.options!.trim())?.[raw];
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
}

/** Columns that are always read: the record's identity and when it last changed. */
const ROW_IDENTITY = ['name', 'id', 'version', 'modified_at'];
const SYSTEM_COLUMNS = new Set([...ROW_IDENTITY, 'created_at', 'owner', 'created_by', 'modified_by']);
const MAX_PROJECTED = 32;

/** The columns on screen: the person's choice, or the list's defaults. */
function shownColumns(schema: BaobabResourceDefinition, chosen: string[] | null): Set<string> {
  return new Set(chosen ?? buildListColumns(schema).map(column => column.key));
}

/**
 * The fields a list page needs, so wide documents do not send every field for every row. Undefined (the whole row)
 * when a shown column is not a stored column, or there are too many to select.
 */
function listFields(schema: BaobabResourceDefinition, chosen: string[] | null, order: ListOrder | null): string[] | undefined {
  const stored = new Map(schema.fields.map(field => [field.fieldname, field]));
  const wanted = [...new Set([...ROW_IDENTITY, ...shownColumns(schema, chosen), ...(order ? [order.field] : [])])];
  const selectable = wanted.every(key => {
    if (SYSTEM_COLUMNS.has(key)) return true;
    const field = stored.get(key);
    return !!field && (field.storage === 'physical' || field.storage === 'system' || field.fieldtype?.toLowerCase() === 'link');
  });
  return selectable && wanted.length <= MAX_PROJECTED ? wanted : undefined;
}
