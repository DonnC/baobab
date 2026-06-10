import { Injectable, inject } from '@angular/core';
import { Observable, combineLatest, map } from 'rxjs';

import { BaobabHttpService } from '../../data-access/api/baobab-http.service';
import { SchemaCacheService } from '../../data-access/cache/schema-cache.service';
import { BaobabDocument, BaobabResourceDefinition } from '../../data-access/models/baobab-api.models';
import { ListViewColumn, buildListColumns } from '../../utils/helpers/list-view.helper';

export interface ListViewVm {
  doctype: string;
  schema: BaobabResourceDefinition;
  columns: ListViewColumn[];
  rows: BaobabDocument[];
}

@Injectable({ providedIn: 'root' })
export class ListViewFacade {
  private readonly http = inject(BaobabHttpService);
  private readonly cache = inject(SchemaCacheService);

  load(doctype: string): Observable<ListViewVm> {
    return combineLatest({
      schema: this.cache.getSchema(doctype),
      rows: this.http.getList(doctype)
    }).pipe(
      map(({ schema, rows }) => ({
        doctype,
        schema,
        columns: buildListColumns(schema),
        rows
      }))
    );
  }
}
