import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, map } from 'rxjs';

import { silentHttpContext } from '../../core/interceptors/http-context-tokens';
import { API_BASE_URL } from '../../utils/constants/api-endpoints.const';

const BASE = `${API_BASE_URL}/api/document`;
const enc = encodeURIComponent;

/** Submit, cancel and amend of final documents; each answers with the record as it now is. */
@Injectable({ providedIn: 'root' })
export class FinalDocumentService {
  private readonly http = inject(HttpClient);

  submit(type: string, name: string): Observable<Record<string, unknown>> {
    return this.http.post<Record<string, unknown>>(`${BASE}/${enc(type)}/${enc(name)}/submit`, {});
  }

  cancel(type: string, name: string, reason: string): Observable<Record<string, unknown>> {
    return this.http.post<Record<string, unknown>>(`${BASE}/${enc(type)}/${enc(name)}/cancel`, { reason });
  }

  /** The new draft. */
  amend(type: string, name: string): Observable<Record<string, unknown>> {
    return this.http.post<Record<string, unknown>>(`${BASE}/${enc(type)}/${enc(name)}/amend`, {});
  }

  /** Submits every draft the filters match, in the background; returns the background job. */
  submitAll(type: string, filters: unknown[]): Observable<{ job: string }> {
    return this.http.post<{ job: string }>(`${BASE}/${enc(type)}/submit-all`, { filters });
  }

  /** Cancels every submitted record the filters match, with one reason, in the background; returns the job. */
  cancelAll(type: string, filters: unknown[], reason: string): Observable<{ job: string }> {
    return this.http.post<{ job: string }>(`${BASE}/${enc(type)}/cancel-all`, { filters, reason });
  }

  /** The name of the copy made from a cancelled record, or null: one narrow read of one field. */
  amendedCopy(type: string, id: string): Observable<string | null> {
    const filters = encodeURIComponent(JSON.stringify([['amended_from', '=', id]]));
    return this.http.get<Array<{ name?: string }>>(
      `${BASE}/${enc(type)}?filters=${filters}&fields=name&limit=1&count=false&order_by=created_at&order=desc`,
      { context: silentHttpContext() }).pipe(map(rows => rows[0]?.name ?? null));
  }
}
