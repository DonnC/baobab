import { randomId } from '../../utils/helpers/random-id';
import { HttpClient } from '@angular/common/http';
import { Injectable, effect, inject, signal } from '@angular/core';
import { RequestContextService } from '../../core/auth/request-context.service';
import { silentHttpContext } from '../../core/interceptors/http-context-tokens';

export interface AutomationSummary {
  id: string; workflow: string; version: string; state: string; control: string;
  node: string; reason: string | null; createdAt: string; updatedAt: string; revision: number; pendingDeliveries: number; instanceKey?: string;
  referenceType?: string | null; referenceId?: string | null; parentRun?: string | null;
}

/** Badge colours by run state, shared by every automation view. */
export function runStateClass(state: string): string {
  return state === 'COMPLETED' ? 'bg-brand/10 text-brand' : ['BLOCKED', 'RECONCILING', 'FAILED'].includes(state)
    ? 'bg-warning/10 text-warning' : state === 'RUNNING' ? 'bg-sky-500/10 text-sky-700' : 'bg-muted text-muted-foreground';
}

export interface AutomationBot { name: string; version: string; title?: string | null; description?: string | null; documents: string[]; runtime: string; app: string; steps: number; triggers: number; }

/** A bot descriptor as written in rpa.json: step implementations are keys the server turns into pinned ids. */
export interface BotDescriptor { name: string; version: string; start: string; nodes: Record<string, unknown>; ends: string[]; startRoles?: string[]; }
export interface AutomationOverview {
  total: number; states: Record<string, number>; last24Hours: number; completionRate: number; nativeImplementations: number;
  workers: { principal: string; incarnation: string; label: string; runtime: string; lastSeen: string; online: boolean; implementations: string[] }[];
  bots: { name: string; version: string; runtime: string; steps: number; runs: number }[];
}
export interface AutomationDefinition { name: string; version: string; start?: string; nodes: Record<string, { outcomes: Record<string, string>; resource?: string | null }>; }
export interface AutomationRun {
  id: string; state: string; node: string; reason: string | null; resource: string | null;
  definition: AutomationDefinition;
  outputs?: Record<string, unknown>;
  checkpoint?: Record<string, unknown>;
  evidence?: { messageId: string; kind: string; title: string; reference: string; node: string; at: string; worker: string }[];
  history: { type: string; detail: string; at: string; actor: string }[];
  deliveries: { id: string; destination: string; state: string; attempts: number }[];
}

@Injectable({ providedIn: 'root' })
export class AutomationService {
  private readonly http = inject(HttpClient);
  private readonly context = inject(RequestContextService);
  readonly access = signal({ enabled: false, read: false, operate: false });
  private readonly options = { headers: { 'X-Baobab-Automation-Protocol': 'experimental-1' }, context: silentHttpContext() };
  constructor() {
    effect(onCleanup => {
      this.context.tenantId();
      if (!this.context.actor()) { this.access.set({ enabled: false, read: false, operate: false }); return; }
      this.access.set({ enabled: false, read: false, operate: false });
      const subscription = this.http.get<{ enabled: boolean; read: boolean; operate: boolean }>('/api/automation/access', this.options)
        .subscribe({ next: value => this.access.set(value), error: () => this.access.set({ enabled: false, read: false, operate: false }) });
      onCleanup(() => subscription.unsubscribe());
    });
  }
  list(offset = 0, state = '', workflow = '') { return this.http.get<AutomationSummary[]>(`/api/automation/runs?limit=50&offset=${offset}&state=${encodeURIComponent(state)}&workflow=${encodeURIComponent(workflow)}`, this.options); }
  overview() { return this.http.get<AutomationOverview>('/api/automation/overview', this.options); }
  fileUrl(id: string) { return `/api/core/files/${encodeURIComponent(id)}/download?tenant=${encodeURIComponent(this.context.tenantId())}`; }
  definitions() { return this.http.get<AutomationDefinition[]>('/api/automation/definitions', this.options); }
  /** Runs about one document, newest first. The reference is the document's name. */
  forDocument(documentType: string, name: string) {
    const query = `referenceType=${encodeURIComponent(documentType)}&reference=${encodeURIComponent(name)}&limit=20`;
    return this.http.get<AutomationSummary[]>(`/api/automation/runs?${query}`, this.options);
  }
  /** Bots matching a search, and working on a document type when given. */
  bots(search = '', document = '') {
    const query = new URLSearchParams();
    if (search) query.set('search', search);
    if (document) query.set('document', document);
    return this.http.get<AutomationBot[]>(`/api/automation/bots?${query}`, this.options);
  }
  /** Starts a bot's latest version about one record. The server checks the user may edit that record. */
  startFor(bot: string, documentType: string, name: string) {
    const instanceKey = `desk:${documentType}:${name}:${randomId()}`;
    return this.submit({ workflow: bot, instanceKey, input: {}, referenceType: documentType, reference: name });
  }
  /** Publishes an external bot from its descriptor and allows one worker identity to run it. */
  registerBot(descriptor: BotDescriptor, principal: string, runtime: string) {
    return this.http.post<unknown>('/api/automation/external/descriptors', { descriptor, principal, runtime }, this.options);
  }
  read(id: string) { return this.http.get<AutomationRun>(`/api/automation/runs/${encodeURIComponent(id)}`, this.options); }
  submit(body: unknown) { return this.http.post<AutomationRun>('/api/automation/runs', body, this.options); }
  action(id: string, action: string, body: unknown = {}) {
    return this.http.post<AutomationRun>(`/api/automation/runs/${encodeURIComponent(id)}/${action}`, body, this.options);
  }
}
