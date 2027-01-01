import { Injectable, inject } from '@angular/core';
import { Client, IMessage } from '@stomp/stompjs';
import { BehaviorSubject, Observable, Subject } from 'rxjs';

import { RequestContextService } from '../auth/request-context.service';
import { RealtimeMessage } from '../../data-access/models/baobab-api.models';
import { WS_BASE_PATH } from '../../utils/constants/api-endpoints.const';

export const VERSION_RECORDED_CATEGORY = 'document.version.recorded';
/** Records of a type changed; the message names only the type. */
export const DOCUMENTS_CHANGED_CATEGORY = 'documents.changed';

const USER_NOTIFICATIONS_DESTINATION = '/user/queue/notifications';
/** Who else has a record open, and live progress of the person's own long work. */
const USER_PRESENCE_DESTINATION = '/user/queue/presence';
const USER_PROGRESS_DESTINATION = '/user/queue/progress';
export const PRESENCE_CATEGORY = 'presence';
export const PROGRESS_CATEGORY = 'progress';
const tenantDocumentsDestination = (tenantId: string): string => `/topic/tenant/${tenantId}/documents`;
const socketProtocol = (): 'ws:' | 'wss:' => (location.protocol === 'https:' ? 'wss:' : 'ws:');
const socketUrl = (): string => `${socketProtocol()}//${location.host}${WS_BASE_PATH}`;

@Injectable({ providedIn: 'root' })
export class RealtimeService {
  private readonly context = inject(RequestContextService);
  private readonly connectionSubject = new BehaviorSubject<'idle' | 'connecting' | 'connected'>('idle');

  private readonly documentEventsSubject = new Subject<RealtimeMessage>();
  readonly documentEvents$ = this.documentEventsSubject.asObservable();

  private client: Client | null = null;
  private connectedTenant: string | null = null;

  readonly connection$: Observable<'idle' | 'connecting' | 'connected'> = this.connectionSubject.asObservable();

  connect(): void {
    // A browser WebSocket cannot send the Bearer header, but it does send the session cookie, which
    // the server checks at the handshake. A page holding a bare token therefore stays offline.
    if (this.context.accessToken() || !this.context.actor()) {
      this.disconnect();
      return;
    }
    const tenantId = this.context.tenantId();
    if (this.client?.active && this.connectedTenant === tenantId) {
      return;
    }

    this.disconnect();
    this.connectionSubject.next('connecting');

    const signedIn = this.context.browserSession();
    this.client = new Client({
      // The handshake cannot carry headers, so the tenant travels in the URL; the cookie proves who it is.
      brokerURL: `${socketUrl()}?tenant=${encodeURIComponent(tenantId)}`,
      reconnectDelay: 5000,
      connectHeaders: signedIn
        ? { 'X-Baobab-Tenant': tenantId }
        : { 'X-Baobab-Tenant': tenantId, 'X-Baobab-Actor': this.context.actor() }
    });

    this.client.onConnect = () => {
      this.connectedTenant = tenantId;
      this.connectionSubject.next('connected');
      this.subscribe(USER_NOTIFICATIONS_DESTINATION);
      this.subscribe(USER_PRESENCE_DESTINATION);
      this.subscribe(USER_PROGRESS_DESTINATION);
      this.subscribe(tenantDocumentsDestination(tenantId));
    };

    this.client.onStompError = () => this.connectionSubject.next('idle');
    this.client.onWebSocketClose = () => this.connectionSubject.next('idle');
    this.client.activate();
  }

  disconnect(): void {
    this.connectedTenant = null;
    this.client?.deactivate();
    this.client = null;
    this.connectionSubject.next('idle');
  }

  private subscribe(destination: string): void {
    this.client?.subscribe(destination, message => this.push(this.parseMessage(message)));
  }

  private parseMessage(message: IMessage): RealtimeMessage {
    return JSON.parse(message.body) as RealtimeMessage;
  }

  private push(message: RealtimeMessage): void {
    this.documentEventsSubject.next(message);
  }
}
