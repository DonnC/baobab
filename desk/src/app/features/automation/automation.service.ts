import { map, switchMap } from 'rxjs';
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
      // The overview answers what this person may do; when automation is off it says only that.
      const subscription = this.http.get<{ enabled: boolean; read: boolean; operate: boolean }>('/api/automation/overview', this.options)
        .subscribe({ next: value => this.access.set({ enabled: value.enabled, read: value.read, operate: value.operate }),
          error: () => this.access.set({ enabled: false, read: false, operate: false }) });
      onCleanup(() => subscription.unsubscribe());
    });
  }
  /** Runs newest first, read as AutomationRun documents. */
  list(offset = 0, state = '', workflow = '') {
    return this.runs({ state, workflow }, 50, offset);
  }
  overview() { return this.http.get<AutomationOverview>('/api/automation/overview', this.options); }
  fileUrl(id: string) { return `/api/core/files/${encodeURIComponent(id)}/download?tenant=${encodeURIComponent(this.context.tenantId())}`; }
  /** Every bot's steps and outcomes, from the AutomationBot documents. */
  definitions() {
    return this.botDocuments().pipe(map(bots => bots.map(bot => ({ ...(parse(bot['definition'], {}) as AutomationDefinition),
      name: String(bot['workflow']), version: String(bot['version']) }))));
  }
  /** Runs about one document, newest first. The reference is the document's id, as the run records it. */
  forDocument(documentType: string, id: string) {
    return this.runs({ reference_type: documentType, reference_id: id }, 20, 0);
  }
  /** Bots matching a search, and working on a document type when given. A site has a bounded number of bots. */
  bots(search = '', document = '') {
    const text = search.toLowerCase();
    return this.botDocuments().pipe(map(bots => bots.map(bot => ({
      name: String(bot['workflow']), version: String(bot['version']), title: bot['title'] as string | null, description: bot['description'] as string | null,
      documents: String(bot['documents'] ?? '').split(/,\s*/).filter(Boolean), runtime: String(bot['runtime'] ?? ''), app: String(bot['app'] ?? ''),
      steps: Number(bot['steps'] ?? 0), triggers: Number(bot['triggers'] ?? 0)
    } as AutomationBot)).filter(bot => (!text || [bot.name, bot.title, bot.description, bot.app].some(v => v?.toLowerCase().includes(text)))
      && (!document || bot.documents.includes(document)))));
  }
  /** Starts a bot's latest version about one record. The server checks the user may edit that record. */
  startFor(bot: string, documentType: string, name: string) {
    const instanceKey = `desk:${documentType}:${name}:${randomId()}`;
    return this.submit({ workflow: bot, instanceKey, input: {}, referenceType: documentType, reference: name });
  }
  /** Publishes an external bot from its descriptor and allows one worker identity to run it. */
  registerBot(descriptor: BotDescriptor, principal: string, runtime: string) {
    return this.http.post<unknown>('/api/automation/bots', { descriptor, principal, runtime }, this.options);
  }
  /** One run with its history, evidence and deliveries, from the AutomationRun document. */
  read(id: string) {
    return this.http.get<Record<string, unknown>>(`/api/document/AutomationRun/${encodeURIComponent(id)}`, { context: silentHttpContext() })
      .pipe(map(document => toRun(document)));
  }
  submit(body: unknown) { return this.http.post<AutomationRun>('/api/automation/runs', body, this.options); }
  /** An operator command: control/PAUSE, control/RUN, control/STOP, retry, cleanup, reconcile or deliveries/{id}/retry. */
  action(id: string, action: string, body: Record<string, unknown> = {}) {
    const delivery = /^deliveries\/(.+)\/retry$/.exec(action)?.[1];
    const command = delivery ? 'retry-delivery' : ({ 'control/PAUSE': 'pause', 'control/RUN': 'resume', 'control/STOP': 'stop' } as Record<string, string>)[action] ?? action;
    return this.http.post<unknown>(`/api/automation/runs/${encodeURIComponent(id)}/commands`, { ...body, command, delivery }, this.options)
      .pipe(switchMap(() => this.read(id)));
  }

  private runs(filters: Record<string, string>, limit: number, offset: number) {
    const params: Record<string, string | number> = { limit, offset };
    for (const [field, value] of Object.entries(filters)) if (value) params[field] = value;
    return this.http.get<Record<string, unknown>[]>('/api/document/AutomationRun', { params, context: silentHttpContext() })
      .pipe(map(rows => rows.map(row => ({
        id: String(row['name']), workflow: String(row['workflow']), version: String(row['version']), state: String(row['state']),
        control: String(row['control']), node: String(row['node'] ?? ''), reason: (row['reason'] as string) ?? null,
        createdAt: String(row['created_at'] ?? row['creation'] ?? ''), updatedAt: String(row['modified_at'] ?? row['modified'] ?? ''),
        revision: Number(row['revision'] ?? 0), pendingDeliveries: Number(row['pending_deliveries'] ?? 0), instanceKey: row['instance_key'] as string,
        referenceType: row['reference_type'] as string ?? null, referenceId: row['reference_id'] as string ?? null, parentRun: row['parent_run'] as string ?? null
      } as AutomationSummary))));
  }
  private botDocuments() {
    return this.http.get<Record<string, unknown>[]>('/api/document/AutomationBot', { params: { limit: 200 }, context: silentHttpContext() });
  }
}

function parse(value: unknown, fallback: unknown): unknown {
  if (typeof value !== 'string' || !value) return fallback;
  try { return JSON.parse(value); } catch { return fallback; }
}

function toRun(document: Record<string, unknown>): AutomationRun {
  return {
    id: String(document['name']), state: String(document['state']), node: String(document['node'] ?? ''),
    reason: (document['reason'] as string) ?? null, resource: (document['resource'] as string) ?? null,
    definition: parse(document['definition'], { name: document['workflow'], version: document['version'], nodes: {} }) as AutomationDefinition,
    outputs: parse(document['outputs'], undefined) as Record<string, unknown> | undefined,
    checkpoint: parse(document['checkpoint'], undefined) as Record<string, unknown> | undefined,
    evidence: parse(document['evidence'], undefined) as AutomationRun['evidence'],
    history: parse(document['history'], []) as AutomationRun['history'],
    deliveries: parse(document['deliveries'], []) as AutomationRun['deliveries'],
    workflow: String(document['workflow'] ?? ''), instanceKey: (document['instance_key'] as string) ?? undefined,
    createdAt: String(document['created_at'] ?? document['creation'] ?? ''), updatedAt: String(document['modified_at'] ?? document['modified'] ?? '')
  } as AutomationRun;
}
