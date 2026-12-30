import { HttpClient } from '@angular/common/http';
import { DestroyRef, Injectable, computed, inject, signal } from '@angular/core';
import { firstValueFrom } from 'rxjs';

import { BrowserSession } from '../auth/browser-session';
import { silentHttpContext } from '../interceptors/http-context-tokens';
import { InboxItem, NotificationInboxService } from './notification-inbox.service';

export interface PopupItem extends InboxItem {
  body?: string;
  action_label?: string;
  needs_acknowledgement?: boolean;
  show_until?: string;
}

const INBOX_PATH = '/api/notifications/inbox';

/**
 * Pop-up notices: asked for once when Desk opens, shown one after another. Closing marks one read; Remind me later
 * puts it off until the next sign-in, or a few hours; one that needs acknowledgement ends only with "I've read this".
 */
@Injectable({ providedIn: 'root' })
export class PopupService {
  private readonly http = inject(HttpClient);
  private readonly session = inject(BrowserSession);
  private readonly inbox = inject(NotificationInboxService);
  private readonly queue = signal<PopupItem[]>([]);
  readonly current = computed(() => this.queue()[0] ?? null);
  readonly busy = signal(false);

  constructor() {
    inject(DestroyRef).onDestroy(this.session.onEnd(() => this.queue.set([])));
  }

  async load(): Promise<void> {
    const session = this.session.current();
    try {
      const page = await firstValueFrom(this.http.get<{ items: PopupItem[] }>('/api/notifications/dialogs', { context: silentHttpContext() }));
      if (this.session.isCurrent(session)) this.queue.set(page.items ?? []);
    } catch {
      // Signed out or offline: no pop-ups this time.
    }
  }

  /** Closed: read, so it does not come back. */
  close(item: PopupItem): Promise<void> {
    return this.answer(item, () => this.inbox.markRead(item));
  }

  remindLater(item: PopupItem): Promise<void> {
    return this.answer(item, () => this.post(item, 'remind-later'));
  }

  acknowledge(item: PopupItem): Promise<void> {
    return this.answer(item, () => this.post(item, 'acknowledge').then(() => this.inbox.load()));
  }

  private async answer(item: PopupItem, send: () => Promise<unknown>): Promise<void> {
    this.busy.set(true);
    try {
      await send();
      this.queue.update(items => items.filter(entry => entry.name !== item.name));
    } finally {
      this.busy.set(false);
    }
  }

  private post(item: PopupItem, action: string): Promise<unknown> {
    return firstValueFrom(this.http.post(`${INBOX_PATH}/${encodeURIComponent(item.name)}/${action}`, {}));
  }
}
