import { Injectable, inject } from '@angular/core';
import { Observable, catchError, combineLatest, forkJoin, map, of, switchMap } from 'rxjs';

import { BaobabHttpService } from '../../data-access/api/baobab-http.service';
import { SchemaCacheService } from '../../data-access/cache/schema-cache.service';
import { BaobabDocument, BaobabResourceDefinition } from '../../data-access/models/baobab-api.models';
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
      rows: this.http.getListPage(doctype, pageSize, page * pageSize).pipe(
        catchError(() => of([]))
      )
    }).pipe(
      switchMap(({ schema, rows }) =>
        this.hydrateRows(doctype, rows).pipe(
          map(hydratedRows => ({
            doctype,
            schema,
            columns: buildListColumns(schema),
            rows: hydratedRows,
            page,
            pageSize,
            hasNextPage: rows.length === pageSize,
            hasPreviousPage: page > 0
          }))
        )
      )
    );
  }

  private hydrateRows(doctype: string, rows: BaobabDocument[]): Observable<BaobabDocument[]> {
    if (doctype !== 'File' || rows.length === 0) {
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
}
