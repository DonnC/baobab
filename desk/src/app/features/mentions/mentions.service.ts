import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, catchError, combineLatest, from, map, of, switchMap, take } from 'rxjs';

import { silentHttpContext } from '../../core/interceptors/http-context-tokens';
import { ShellStateService } from '../shell/shell-state.service';
import { BaobabHttpService } from '../../data-access/api/baobab-http.service';
import { API_BASE_URL } from '../../utils/constants/api-endpoints.const';
import { BaobabLinkDataSourceService } from '../document-view/baobab-link-data-source.service';

export interface MentionPerson {
  id: string;
  label: string;
  email: string;
  /** False when the record is closed to them, so they would not be told. */
  canOpen: boolean;
}

export interface MentionChoice {
  kind: 'person' | 'type' | 'record';
  type: string;
  id: string;
  label: string;
  detail: string;
  canOpen: boolean;
}

const CHOICES = 8;
const TYPES = 4;
const CORE_MODULE = 'core';

/** What can be mentioned while writing about a record: people first, then records by document type. */
@Injectable({ providedIn: 'root' })
export class MentionsService {
  private readonly http = inject(HttpClient);
  private readonly api = inject(BaobabHttpService);
  private readonly shell = inject(ShellStateService);
  private readonly links = inject(BaobabLinkDataSourceService);

  /** People, and the document types the user can read, matching `query`. */
  search(documentType: string, name: string, query: string): Observable<MentionChoice[]> {
    return combineLatest([this.people(documentType, name, query), this.types(query)])
      .pipe(map(([people, types]) => [...people, ...types]));
  }

  records(documentType: string, query: string): Observable<MentionChoice[]> {
    return from(this.links.findRecords(documentType, query, CHOICES)).pipe(map(records => records.map(record => ({
      kind: 'record' as const, type: documentType, id: record.id, label: record.name, detail: record.title, canOpen: true
    }))));
  }

  private people(documentType: string, name: string, query: string): Observable<MentionChoice[]> {
    return this.http.get<MentionPerson[]>(
      `${API_BASE_URL}/api/mentions/${encodeURIComponent(documentType)}/${encodeURIComponent(name)}/people`,
      { params: { q: query, limit: CHOICES }, context: silentHttpContext() }
    ).pipe(map(people => people.map(person => ({
      kind: 'person' as const, type: 'User', id: person.id, label: person.label, detail: person.email, canOpen: person.canOpen
    }))), catchError(() => of([])));
  }

  private types(query: string): Observable<MentionChoice[]> {
    if (!query) return of([]);
    return this.shell.status$.pipe(
      take(1),
      switchMap(status => this.api.getLookupOptions('/api/core/document/Document/options', query, 50, {}).pipe(
        map(response => (response?.items ?? [])
          .filter(item => item['description'] !== CORE_MODULE && status.security?.documents?.[String(item['id'])]?.read)
          .slice(0, TYPES)
          .map(item => ({ kind: 'type' as const, type: String(item['id']), id: String(item['id']), label: String(item['title']), detail: '', canOpen: true })))
      )),
      catchError(() => of([]))
    );
  }
}
