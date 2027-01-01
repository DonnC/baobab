import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';

import { silentHttpContext } from '../../core/interceptors/http-context-tokens';
import { API_BASE_URL } from '../../utils/constants/api-endpoints.const';

export type ShareAccess = 'Read' | 'Edit';
export type ShareRecipientType = 'User' | 'Role';

/** What the signed-in user may do with one record. `direct` is false when only a share lets them open it. */
export interface RecordAccess {
  read: boolean;
  write: boolean;
  delete: boolean;
  share: boolean;
  direct: boolean;
  /** Final documents only: the record's next step is open to this person. */
  submit?: boolean;
  cancel?: boolean;
  amend?: boolean;
}

export interface RecordShare {
  id: string;
  recipientType: ShareRecipientType;
  recipient: string;
  access: ShareAccess;
  expiresAt: string | null;
  expired: boolean;
  sharedBy: string;
  reason: string | null;
  /** Set when the person holds a part in the record, such as reviewer, given by the app; empty for a plain share. */
  relation?: string | null;
  relationLabel?: string | null;
}

export interface ShareRecipient {
  recipientType: ShareRecipientType;
  id: string;
  label: string;
  description: string;
}

export interface SharedRecord {
  documentType: string;
  documentLabel: string;
  name: string;
  title: string;
  access: ShareAccess;
  expiresAt: string | null;
  sharedBy: string;
  sharedAt: string;
}

@Injectable({ providedIn: 'root' })
export class RecordSharingService {
  private readonly http = inject(HttpClient);

  access(documentType: string, name: string): Observable<RecordAccess> {
    return this.http.get<RecordAccess>(`${this.record(documentType, name)}/access`, { context: silentHttpContext() });
  }

  shares(documentType: string, name: string): Observable<RecordShare[]> {
    return this.http.get<RecordShare[]>(this.record(documentType, name), { context: silentHttpContext() });
  }

  recipients(documentType: string, name: string, query: string): Observable<ShareRecipient[]> {
    return this.http.get<ShareRecipient[]>(`${this.record(documentType, name)}/recipients`, { params: { q: query, limit: 8 } });
  }

  share(documentType: string, name: string, grant: {
    recipientType: ShareRecipientType; recipient: string; access: ShareAccess; expiresAt: string | null; reason?: string | null;
  }): Observable<RecordShare> {
    return this.http.post<RecordShare>(this.record(documentType, name), grant);
  }

  revoke(documentType: string, name: string, id: string): Observable<void> {
    return this.http.delete<void>(`${this.record(documentType, name)}/${encodeURIComponent(id)}`);
  }

  sharedWithMe(limit: number, offset: number): Observable<SharedRecord[]> {
    return this.http.get<SharedRecord[]>(`${API_BASE_URL}/api/shares`, { params: { limit, offset } });
  }

  private record(documentType: string, name: string): string {
    return `${API_BASE_URL}/api/shares/${encodeURIComponent(documentType)}/${encodeURIComponent(name)}`;
  }
}
