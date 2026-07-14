import { Injectable, inject } from '@angular/core';
import { Observable, catchError, combineLatest, forkJoin, map, of, switchMap } from 'rxjs';

import { BaobabHttpService } from '../../data-access/api/baobab-http.service';
import { SchemaCacheService } from '../../data-access/cache/schema-cache.service';
import {
  BaobabDocTypeAuthoringRecord,
  BaobabDocument,
  BaobabResourceDefinition
} from '../../data-access/models/baobab-api.models';
import { ListViewColumn, buildListColumns } from '../../utils/helpers/list-view.helper';

export interface ListViewVm {
  doctype: string;
  schema: BaobabResourceDefinition;
  columns: ListViewColumn[];
  rows: BaobabDocument[];
  page: number;
  pageSize: number;
  hasNextPage: boolean;
  hasPreviousPage: boolean;
}

@Injectable({ providedIn: 'root' })
export class ListViewFacade {
  private readonly http = inject(BaobabHttpService);
  private readonly cache = inject(SchemaCacheService);

  load(doctype: string, page: number, pageSize: number): Observable<ListViewVm> {
    return combineLatest({
      schema: this.cache.getSchema(doctype),
      authoring: this.cache.getAuthoring(doctype).pipe(catchError(() => of(null))),
      rows: this.http.getListPage(doctype, pageSize, page * pageSize).pipe(
        catchError(() => of([]))
      )
    }).pipe(
      switchMap(({ schema, authoring, rows }) => {
        const mergedSchema = this.mergeSchemaWithAuthoring(schema, authoring);
        return this.hydrateRows(doctype, mergedSchema, rows).pipe(
          map(hydratedRows => ({
            doctype,
            schema: mergedSchema,
            columns: buildListColumns(mergedSchema),
            rows: hydratedRows,
            page,
            pageSize,
            hasNextPage: rows.length === pageSize,
            hasPreviousPage: page > 0
          }))
        );
      })
    );
  }

  private mergeSchemaWithAuthoring(
    schema: BaobabResourceDefinition,
    authoring: BaobabDocTypeAuthoringRecord | null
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
          fieldtype: authoredField.fieldtype,
          in_list_view: authoredField.in_list_view,
          options: authoredField.options ?? field.options
        };
      })
    };
  }

  private hydrateRows(
    doctype: string,
    schema: BaobabResourceDefinition,
    rows: BaobabDocument[]
  ): Observable<BaobabDocument[]> {
    if (rows.length === 0) {
      return of(rows);
    }

    return combineLatest([
      this.hydrateFileRows(doctype, rows),
      this.hydrateLinkedDisplayRows(schema, rows)
    ]).pipe(
      map(([fileRows, displayRows]) =>
        fileRows.map((row, index) => {
          const display = (displayRows[index]['__display'] as Record<string, string> | undefined) ?? {};
          return Object.keys(display).length > 0
            ? { ...row, __display: display }
            : row;
        })
      )
    );
  }

  private hydrateFileRows(doctype: string, rows: BaobabDocument[]): Observable<BaobabDocument[]> {
    if (doctype !== 'File') {
      return of(rows);
    }

    return forkJoin(
      rows.map(row => {
        const name = typeof row['name'] === 'string' ? row['name'] : null;
        if (!name) {
          return of(row);
        }

        return this.http.getFile(name).pipe(
          map(file => ({
            ...row,
            file_name: file.name ?? row['file_name'],
            file_url: file.url ?? row['file_url'],
            content_type: file.type ?? row['content_type'],
            file_size: file.size ?? row['file_size'],
            ...(file.metadata ?? {})
          })),
          catchError(() => of(row))
        );
      })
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
      const targetDoctype = field.options?.trim();
      if (!targetDoctype) {
        return [];
      }

      const uniqueNames = [...new Set(
        rows
          .map(row => row[field.fieldname])
          .filter((value): value is string => typeof value === 'string' && value.trim().length > 0)
      )];

      return uniqueNames.map(name => ({ fieldname: field.fieldname, targetDoctype, name }));
    });

    if (lookups.length === 0) {
      return of(rows);
    }

    return forkJoin(
      lookups.map(lookup =>
        combineLatest([
          this.cache.getSchema(lookup.targetDoctype),
          this.cache.getDocument(lookup.targetDoctype, lookup.name).pipe(catchError(() => of(null)))
        ]).pipe(
          map(([targetSchema, targetDocument]) => ({
            ...lookup,
            display: this.resolveLinkedDisplayValue(targetSchema, targetDocument, lookup.name)
          }))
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
