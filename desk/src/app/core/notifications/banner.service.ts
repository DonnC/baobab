import { HttpClient } from '@angular/common/http';
import { DestroyRef, Injectable, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { filter, firstValueFrom } from 'rxjs';

import { BrowserSession } from '../auth/browser-session';
import { silentHttpContext } from '../interceptors/http-context-tokens';
import { RealtimeService } from '../realtime/realtime.service';
import { InboxItem, NOTIFICATION_CATEGORY, NotificationInboxService } from './notification-inbox.service';

export interface BannerItem extends InboxItem {
  show_until?: string;
}

interface BannerPage {
  items: BannerItem[];
  count: number;
}

/**
 * The announcements showing across the top of Desk: the server sends the newest three and how many there are.
 * They are notifications, so the same hint that refreshes the bell refreshes them, and closing one marks it read.
 */
@Injectable({ providedIn: 'root' })
export class BannerService {
  private readonly http = inject(HttpClient);
  private readonly session = inject(BrowserSession);
  private readonly inbox = inject(NotificationInboxService);
  readonly items = signal<BannerItem[]>([]);
  readonly count = signal(0);

  constructor() {
    inject(RealtimeService).documentEvents$
      .pipe(filter(message => message.category === NOTIFICATION_CATEGORY), takeUntilDestroyed(inject(DestroyRef)))
      .subscribe(() => void this.load());
    inject(DestroyRef).onDestroy(this.session.onEnd(() => {
      this.items.set([]);
      this.count.set(0);
    }));
  }

  async load(): Promise<void> {
    const session = this.session.current();
    try {
      const page = await firstValueFrom(this.http.get<BannerPage>('/api/notifications/banners', { context: silentHttpContext() }));
      if (!this.session.isCurrent(session)) return;
      this.items.set(page.items ?? []);
      this.count.set(page.count ?? 0);
    } catch {
      // Signed out or offline: the banners stay as they were.
    }
  }

  /** Closed for this person on every device; it stays in the bell, read. */
  async close(item: BannerItem): Promise<void> {
    this.items.update(items => items.filter(entry => entry.name !== item.name));
    this.count.update(count => Math.max(0, count - 1));
    await this.inbox.markRead(item);
    await this.load();
  }
}
