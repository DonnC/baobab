import { HttpClient } from '@angular/common/http';
import { DestroyRef, Injectable, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { filter, firstValueFrom } from 'rxjs';

import { silentHttpContext } from '../interceptors/http-context-tokens';
import { RealtimeService } from '../realtime/realtime.service';
import { BrowserSession } from '../auth/browser-session';

export const NOTIFICATION_CATEGORY = 'notification';
const INBOX_PATH = '/api/notifications/inbox';
const INBOX_PAGE = 30;

/** One item in the signed-in user's notification inbox. */
export interface InboxItem {
  name: string;
  title: string | null;
  message: string | null;
  link: string | null;
  document_type: string | null;
  document: string | null;
  category: string | null;
  priority: string | null;
  read: boolean;
  created_at: string;
}

interface InboxPage {
  items: InboxItem[];
  unread: number;
}

/**
 * The bell's data: stored in-app notifications. The server sends only an identifier hint over the
 * WebSocket when one arrives, and the inbox is fetched again.
 */
@Injectable({ providedIn: 'root' })
export class NotificationInboxService {
  private readonly http = inject(HttpClient);
  private readonly session = inject(BrowserSession);
  private readonly loaded = signal(false);
  /** The newest load; an older one finishing later is ignored. */
  private loads = 0;
  private inFlight: Promise<void> | null = null;
  private again = false;

  readonly items = signal<InboxItem[]>([]);
  readonly unread = signal(0);
  readonly hasUnread = computed(() => this.unread() > 0);

  constructor() {
    inject(RealtimeService).documentEvents$
      .pipe(filter(message => message.category === NOTIFICATION_CATEGORY), takeUntilDestroyed(inject(DestroyRef)))
      .subscribe(() => void this.load());
    inject(DestroyRef).onDestroy(this.session.onEnd(() => this.reset()));
  }

  /** Loads the inbox once; later calls do nothing until a hint or an action refreshes it. */
  ensureLoaded(): void {
    if (!this.loaded()) void this.load();
  }

  /**
   * Reads the inbox. Hints that arrive while a read is on its way ask for one more read after it, not one each;
   * an answer from before a sign-out, or older than one already shown, is dropped.
   */
  load(): Promise<void> {
    if (this.inFlight) {
      this.again = true;
      return this.inFlight;
    }
    this.inFlight = this.read().finally(() => {
      this.inFlight = null;
      if (this.again) {
        this.again = false;
        void this.load();
      }
    });
    return this.inFlight;
  }

  private async read(): Promise<void> {
    const session = this.session.current();
    const load = ++this.loads;
    try {
      const page = await firstValueFrom(this.http.get<InboxPage>(INBOX_PATH, {
        params: { limit: INBOX_PAGE },
        context: silentHttpContext()
      }));
      if (!this.session.isCurrent(session) || load !== this.loads) return;
      this.items.set(page.items ?? []);
      this.unread.set(page.unread ?? 0);
      this.loaded.set(true);
    } catch {
      // Signed out or offline: the bell stays as it was.
    }
  }

  async markRead(item: InboxItem): Promise<void> {
    if (item.read) return;
    this.items.update(items => items.map(entry => entry.name === item.name ? { ...entry, read: true } : entry));
    this.unread.update(count => Math.max(0, count - 1));
    await this.post(`${INBOX_PATH}/${encodeURIComponent(item.name)}/read`);
  }

  async markAllRead(): Promise<void> {
    this.items.update(items => items.map(entry => ({ ...entry, read: true })));
    this.unread.set(0);
    await this.post(`${INBOX_PATH}/read-all`);
  }

  async dismiss(item: InboxItem): Promise<void> {
    this.items.update(items => items.filter(entry => entry.name !== item.name));
    if (!item.read) this.unread.update(count => Math.max(0, count - 1));
    await this.post(`${INBOX_PATH}/${encodeURIComponent(item.name)}/dismiss`);
  }

  reset(): void {
    this.loads++;
    this.again = false;
    this.items.set([]);
    this.unread.set(0);
    this.loaded.set(false);
  }

  private async post(path: string): Promise<void> {
    try {
      await firstValueFrom(this.http.post(path, {}, { context: silentHttpContext() }));
    } catch {
      await this.load();
    }
  }
}
