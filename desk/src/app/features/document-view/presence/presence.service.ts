import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { silentHttpContext } from '../../../core/interceptors/http-context-tokens';
import { API_BASE_URL } from '../../../utils/constants/api-endpoints.const';

/** Someone else with the record open. */
export interface PresentPerson { user: string; name: string; editing: boolean; since: string; }
export interface PresenceAnswer { others: PresentPerson[]; heartbeat_seconds: number; }

const BASE = `${API_BASE_URL}/api/presence`;
const path = (type: string, name: string): string => `${BASE}/${encodeURIComponent(type)}/${encodeURIComponent(name)}`;

/** Desk's client for /api/presence: says this person has a record open, and asks who else has. */
@Injectable({ providedIn: 'root' })
export class PresenceService {
  private readonly http = inject(HttpClient);

  here(type: string, name: string, editing: boolean): Observable<PresenceAnswer> {
    return this.http.put<PresenceAnswer>(path(type, name), { editing }, { context: silentHttpContext() });
  }

  leave(type: string, name: string): Observable<void> {
    return this.http.delete<void>(path(type, name), { context: silentHttpContext() });
  }
}
