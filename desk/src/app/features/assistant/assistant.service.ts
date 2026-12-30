import { HttpClient, HttpDownloadProgressEvent, HttpEventType } from '@angular/common/http';
import { DestroyRef, Injectable, inject, signal } from '@angular/core';
import { Observable, firstValueFrom } from 'rxjs';
import { silentHttpContext } from '../../core/interceptors/http-context-tokens';
import { BrowserSession } from '../../core/auth/browser-session';

/** The workspace's AI Settings document type, edited by administrators. */
export const AI_SETTINGS_DOCUMENT_TYPE = 'AiSettings';

/** What `/api/ai/status` reports: whether the assistant is on, set up, and what this user may do with it. */
export interface AssistantStatus {
  site_enabled: boolean;
  enabled: boolean;
  configured: boolean;
  can_use: boolean;
  can_configure: boolean;
  can_run_sql: boolean;
  provider?: string | null;
  model?: string | null;
  key_from_server?: boolean;
  knowledge_files: number;
  /** Where questions go: `network` (a model on the organization's network) or `outside` (an AI service). */
  processing?: 'network' | 'outside';
  providers?: { id: string; label: string; requires_api_key: boolean }[];
}

export interface AssistantConversation {
  id: string;
  title: string;
  /** `draft` is a chat about a new record that was not saved; it becomes `record` once the record is saved. */
  mode: 'global' | 'record' | 'draft';
  document_type?: string | null;
  record_name?: string | null;
  modified_at?: string;
  input_tokens?: number;
  output_tokens?: number;
  messages?: AssistantItem[];
  /** Document types the user allowed reading for the whole chat. */
  allowed_reads?: string[];
  /** Older messages exist; `before` reads the page before these. */
  earlier?: boolean;
  before?: string;
}

/** A data action the assistant asked to run as the user. */
export interface AssistantApproval {
  call_id: string;
  tool: string;
  kind: 'READ' | 'WRITE' | 'SQL' | string;
  summary: string;
  document_type?: string;
  changes?: Record<string, { before?: unknown; after?: unknown } | unknown>;
  status?: 'pending' | 'allowed' | 'allowed_for_chat' | 'denied' | 'skipped' | string;
}

/** One thing shown in a chat, in order. */
export type AssistantItem =
  | { role: 'user' | 'assistant'; text: string }
  | { role: 'activity'; summary: string }
  | ({ role: 'approval' } & AssistantApproval)
  | { role: 'proposal'; id?: string; values: Record<string, unknown>; labels?: Record<string, string>; reason?: string; applied?: boolean }
  | { role: 'error'; code: string; message: string };

/** Server-sent events from `/api/ai/chat` and `/approvals`. */
export type AssistantEvent =
  | { event: 'conversation'; data: { id: string; title: string } }
  | { event: 'text'; data: { text: string } }
  | { event: 'redact'; data: { text: string } }
  | { event: 'activity'; data: { tool: string; summary: string } }
  | { event: 'approval'; data: AssistantApproval }
  | { event: 'proposal'; data: { id?: string; values: Record<string, unknown>; labels?: Record<string, string>; reason?: string } }
  | { event: 'done'; data: { usage: Record<string, number>; waiting: boolean } }
  | { event: 'error'; data: { code: string; message: string } };

export type ApprovalDecision = 'allow' | 'allow_chat' | 'deny';

/**
 * Talks to the assistant API. Answers stream as server-sent events over an ordinary POST, so the request keeps
 * Desk's session, workspace and base-path handling; events are parsed from the growing response text.
 */
@Injectable({ providedIn: 'root' })
export class AssistantService {
  private readonly http = inject(HttpClient);
  private readonly session = inject(BrowserSession);
  private readonly current = signal<AssistantStatus | null>(null);
  private loading: Promise<AssistantStatus | null> | null = null;

  constructor() {
    // What one person may do with the assistant is not what the next may.
    inject(DestroyRef).onDestroy(this.session.onEnd(() => { this.current.set(null); this.loading = null; }));
  }

  /** The last status read; null until {@link loadStatus} has run. */
  readonly status = this.current.asReadonly();

  /** Reads the status once per session; pass `refresh` after settings change. */
  loadStatus(refresh = false): Promise<AssistantStatus | null> {
    if (this.current() && !refresh) return Promise.resolve(this.current());
    const session = this.session.current();
    this.loading ??= firstValueFrom(this.http.get<AssistantStatus>('/api/ai/status', { context: silentHttpContext() }))
      .then(status => {
        if (!this.session.isCurrent(session)) return null;
        this.current.set(status);
        return status;
      })
      .catch(() => { if (this.session.isCurrent(session)) this.current.set(null); return null; })
      .finally(() => { this.loading = null; });
    return this.loading;
  }

  /** Whether this user can chat now: on for the site and workspace, set up, and permitted. */
  available(status = this.current()): boolean {
    return !!status && status.site_enabled && status.enabled && status.configured && status.can_use;
  }

  conversations(documentType?: string | null, recordName?: string | null): Observable<AssistantConversation[]> {
    const params: Record<string, string> = {};
    if (documentType) params['document_type'] = documentType;
    if (recordName) params['record_name'] = recordName;
    return this.http.get<AssistantConversation[]>('/api/ai/conversations', { params });
  }

  /** The conversation's newest messages, or with `before` the page before them. */
  conversation(id: string, before?: string): Observable<AssistantConversation> {
    return this.http.get<AssistantConversation>(`/api/ai/conversations/${encodeURIComponent(id)}`,
      before ? { params: { before } } : {});
  }

  /** Remembers that suggested values were applied, so the chat shows them as applied when reopened. */
  applied(conversation: string, proposal: string): Observable<void> {
    return this.http.post<void>(`/api/ai/conversations/${encodeURIComponent(conversation)}/proposals/${encodeURIComponent(proposal)}/applied`, {},
      { context: silentHttpContext() });
  }

  /** Moves a chat about a new record onto that record once it is saved. */
  attach(conversation: string, recordName: string): Observable<AssistantConversation> {
    return this.http.post<AssistantConversation>(`/api/ai/conversations/${encodeURIComponent(conversation)}/record`,
      { record_name: recordName }, { context: silentHttpContext() });
  }

  /** Removes a chat from the user's lists. The server keeps it and its messages. */
  /** Takes back "allow for this chat" for a document type; returns the types still allowed. */
  revokeReads(id: string, documentType: string): Observable<{ allowed_reads: string[] }> {
    return this.http.delete<{ allowed_reads: string[] }>(
      `/api/ai/conversations/${encodeURIComponent(id)}/allowed-reads/${encodeURIComponent(documentType)}`);
  }

  archive(id: string): Observable<void> {
    return this.http.post<void>(`/api/ai/conversations/${encodeURIComponent(id)}/archive`, {});
  }

  /** Lists the models the saved settings can reach. Administrators only. */
  check(): Observable<{ ok: boolean; models: { id: string; label: string }[] }> {
    return this.http.post<{ ok: boolean; models: { id: string; label: string }[] }>('/api/ai/check', {});
  }

  /** Asks a question. Start a chat beside a form by passing the record (no name for a new one) instead of a conversation id; `draft` carries a new record's unsaved values. */
  ask(message: string, conversation: string | null, record?: { documentType: string; name: string | null } | null,
    draft?: Record<string, unknown>): Observable<AssistantEvent> {
    const body: Record<string, unknown> = { message };
    if (conversation) body['conversation'] = conversation;
    else if (record) {
      body['document_type'] = record.documentType;
      if (record.name) body['record_name'] = record.name;
    }
    if (draft) body['draft'] = draft;
    return this.stream('/api/ai/chat', body);
  }

  /** Answers a pending data action; the assistant then continues. */
  decide(conversation: string, callId: string, decision: ApprovalDecision): Observable<AssistantEvent> {
    return this.stream(`/api/ai/conversations/${encodeURIComponent(conversation)}/approvals`, { call_id: callId, decision });
  }

  private stream(url: string, body: unknown): Observable<AssistantEvent> {
    return new Observable<AssistantEvent>(subscriber => {
      let read = 0;
      let text = '';
      const flush = (final: boolean) => {
        const events = parseServerSentEvents(text, read, final);
        read = events.consumed;
        events.events.forEach(event => subscriber.next(event));
      };
      const subscription = this.http.post(url, body, {
        observe: 'events', reportProgress: true, responseType: 'text', context: silentHttpContext(),
        headers: { Accept: 'text/event-stream' }
      }).subscribe({
        next: event => {
          if (event.type === HttpEventType.DownloadProgress) {
            text = (event as HttpDownloadProgressEvent).partialText ?? text;
            flush(false);
          } else if (event.type === HttpEventType.Response) {
            text = event.body ?? text;
            flush(true);
          }
        },
        error: failure => {
          const message = failure?.error?.detail ?? (typeof failure?.error === 'string' && !failure.error.startsWith('<') ? failure.error : null);
          subscriber.next({ event: 'error', data: { code: failure?.error?.code ?? 'BB-61', message: message ?? 'The assistant could not be reached.' } });
          subscriber.complete();
        },
        complete: () => subscriber.complete()
      });
      return () => subscription.unsubscribe();
    });
  }
}

/**
 * Parses complete server-sent events from `text`, starting at `from`. Returns the events and how far the text was
 * consumed; a trailing partial event is left for the next call unless `final`.
 */
export function parseServerSentEvents(text: string, from: number, final = false): { events: AssistantEvent[]; consumed: number } {
  const events: AssistantEvent[] = [];
  let position = from;
  while (true) {
    const end = nextBoundary(text, position);
    if (end < 0) break;
    const block = text.slice(position, end);
    position = end + (text.startsWith('\r\n\r\n', end) ? 4 : 2);
    const event = parseBlock(block);
    if (event) events.push(event);
  }
  if (final && position < text.length) {
    const event = parseBlock(text.slice(position));
    if (event) events.push(event);
    position = text.length;
  }
  return { events, consumed: position };
}

function nextBoundary(text: string, from: number): number {
  const unix = text.indexOf('\n\n', from);
  const windows = text.indexOf('\r\n\r\n', from);
  if (unix < 0) return windows;
  if (windows < 0) return unix;
  return Math.min(unix, windows);
}

function parseBlock(block: string): AssistantEvent | null {
  let name = 'message';
  const data: string[] = [];
  for (const line of block.split(/\r?\n/)) {
    if (line.startsWith('event:')) name = line.slice(6).trim();
    else if (line.startsWith('data:')) data.push(line.slice(5).replace(/^ /, ''));
  }
  if (!data.length) return null;
  try {
    return { event: name, data: JSON.parse(data.join('\n')) } as AssistantEvent;
  } catch {
    return null;
  }
}
