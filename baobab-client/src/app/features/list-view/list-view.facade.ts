import { Injectable, inject } from '@angular/core';
import { Observable, catchError, combineLatest, map, of } from 'rxjs';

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
      map(({ schema, rows }) => ({
        doctype,
        schema,
        columns: buildListColumns(schema),
        rows,
        page,
        pageSize,
        hasNextPage: rows.length === pageSize,
        hasPreviousPage: page > 0
      }))
    );
  }
}
