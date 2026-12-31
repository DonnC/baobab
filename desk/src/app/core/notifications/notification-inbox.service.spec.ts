import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { Subject } from 'rxjs';

import { RealtimeMessage } from '../../data-access/models/baobab-api.models';
import { RealtimeService } from '../realtime/realtime.service';
import { InboxItem, NotificationInboxService } from './notification-inbox.service';
import { BrowserSession } from '../auth/browser-session';

const item = (name: string, read = false): InboxItem => ({
  name, title: name, message: null, link: null, document_type: null, document: null,
  category: null, priority: 'normal', read, created_at: '2026-12-10T10:00:00Z'
});

const hint = (category: string): RealtimeMessage => ({
  category, title: null, message: null, actionUrl: null, documentType: null, documentName: null,
  createdAt: '2026-12-10T10:00:00Z', payload: {}
});

describe('NotificationInboxService', () => {
  let service: NotificationInboxService;
  let http: HttpTestingController;
  let events: Subject<RealtimeMessage>;

  beforeEach(() => {
    events = new Subject<RealtimeMessage>();
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(), provideHttpClientTesting(),
        { provide: RealtimeService, useValue: { documentEvents$: events.asObservable() } }
      ]
    });
    service = TestBed.inject(NotificationInboxService);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  const answer = (items: InboxItem[], unread: number) =>
    http.expectOne(request => request.url === '/api/notifications/inbox').flush({ items, unread });

  it('loads the inbox and refetches only on a notification hint', async () => {
    const loading = service.load();
    answer([item('a'), item('b', true)], 1);
    await loading;
    expect(service.items().length).toBe(2);
    expect(service.unread()).toBe(1);

    events.next(hint('document.version.recorded'));
    http.expectNone('/api/notifications/inbox?limit=30');

    events.next(hint('notification'));
    answer([item('c'), item('a'), item('b', true)], 2);
    await Promise.resolve();
    expect(service.unread()).toBe(2);
  });

  it('forgets the inbox when the session ends, and drops an answer from before it', async () => {
    const loading = service.load();
    TestBed.inject(BrowserSession).end();
    answer([item('someone-elses')], 1);
    await loading;
    expect(service.items()).toEqual([]);
    expect(service.unread()).toBe(0);

    // The next person's first look reads their own inbox.
    service.ensureLoaded();
    answer([item('mine')], 0);
    await Promise.resolve();
    expect(service.items().map(entry => entry.name)).toEqual(['mine']);
  });

  it('hints during a read ask for one more read, not one each', async () => {
    const first = service.load();
    events.next(hint('notification'));
    events.next(hint('notification'));
    answer([item('a')], 1);
    await first;
    await Promise.resolve();
    answer([item('b'), item('a')], 2);
    await Promise.resolve();
    expect(service.unread()).toBe(2);
  });

  it('marks read and dismisses with an immediate count', async () => {
    const loading = service.load();
    answer([item('a'), item('b')], 2);
    await loading;

    const reading = service.markRead(service.items()[0]);
    expect(service.unread()).toBe(1);
    http.expectOne('/api/notifications/inbox/a/read').flush(item('a', true));
    await reading;

    const dismissing = service.dismiss(service.items()[1]);
    expect(service.items().map(entry => entry.name)).toEqual(['a']);
    expect(service.unread()).toBe(0);
    http.expectOne('/api/notifications/inbox/b/dismiss').flush(null);
    await dismissing;
  });
});
