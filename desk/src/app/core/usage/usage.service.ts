import { HttpClient } from '@angular/common/http';
import { Injectable, inject, signal } from '@angular/core';
import { NavigationEnd, Router } from '@angular/router';
import { filter } from 'rxjs';
import { silentHttpContext } from '../interceptors/http-context-tokens';
import { APP_ROUTE, CORE_DOCUMENTS_ROUTE, DESK_ROUTE } from '../../utils/constants/routes.const';

/** A document type the signed-in person opens often, with how many times. */
export interface OpenedType {
  documentType: string;
  label: string;
  count: number;
}

/** The same type opened again within this time is counted once. */
const REPEAT_MS = 30_000;
const DOCUMENT_PATH = new RegExp(`^/${DESK_ROUTE}/(?:${APP_ROUTE}|${CORE_DOCUMENTS_ROUTE})/([^/?#]+)`);

/**
 * Tells the server which document types this person opens, so the top-bar search and home shortcuts
 * can put their most-used ones first. The server keeps the counts in the shared store; nothing is
 * kept in the browser but the list it reads back.
 */
@Injectable({ providedIn: 'root' })
export class UsageService {
  private readonly http = inject(HttpClient);
  private readonly lastSent = new Map<string, number>();
  private loaded = 0;
  readonly mine = signal<OpenedType[]>([]);

  /** Starts reporting the list and record screens this person opens. */
  watch(router: Router = inject(Router)): void {
    router.events.pipe(filter((event): event is NavigationEnd => event instanceof NavigationEnd))
      .subscribe(event => {
        const type = DOCUMENT_PATH.exec(event.urlAfterRedirects)?.[1];
        if (type) this.opened(decodeURIComponent(type));
      });
  }

  opened(documentType: string, now = Date.now()): void {
    const last = this.lastSent.get(documentType);
    if (last !== undefined && now - last < REPEAT_MS) return;
    this.lastSent.set(documentType, now);
    this.http.post(`/api/usage/opened/${encodeURIComponent(documentType)}`, null, { context: silentHttpContext() })
      .subscribe({ error: () => undefined });
  }

  /** Reads this person's most-used types again, at most once a minute. */
  loadMine(now = Date.now()): void {
    if (now - this.loaded < 60_000) return;
    this.loaded = now;
    this.http.get<OpenedType[]>('/api/usage/mine', { context: silentHttpContext() })
      .subscribe({ next: types => this.mine.set(types), error: () => undefined });
  }
}
