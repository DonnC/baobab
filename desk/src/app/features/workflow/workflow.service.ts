import { randomId } from '../../utils/helpers/random-id';
import { HttpClient } from '@angular/common/http';
import { Injectable, inject, signal } from '@angular/core';
import { Observable, map } from 'rxjs';

import { silentHttpContext } from '../../core/interceptors/http-context-tokens';
import { API_BASE_URL } from '../../utils/constants/api-endpoints.const';

const BASE = `${API_BASE_URL}/api/workflow`;

export interface WorkflowAction { action: string; decision: 'approve' | 'reject' | 'return' | 'move'; reason: boolean; help: string | null; manage?: boolean; }
export interface WorkflowNeeded { who: string; need: number; done: number; }
export interface WorkflowStatus {
  workflow: string; version: number; state: string; kind: string; round: number; revision: number;
  step: string | null; since: string | null; due: string | null; status: string; outcome: string | null; help: string | null;
  needed: WorkflowNeeded[]; my_part: 'maker' | 'approver' | 'delegate' | 'decided' | 'viewer'; why: string | null;
  actions: WorkflowAction[]; returned: { by: string; reason: string; from: string } | null;
  held: { since: string; reason: string; by: string } | null; on_behalf_of: string | null; manage: string[];
}
export interface WorkflowResult { document_type: string; name: string; action: string; ok: boolean; moved: boolean; state: string; error: string | null; message: string | null; }
export interface WorkflowDecision { by: string; name: string | null; action: string; decision: string; reason: string | null; at: string; acted_by: string | null; }
export interface WorkflowStep { step: string; state: string; round: number; revision: number; status: string; outcome: string | null; entered: string; closed: string | null; decisions: WorkflowDecision[]; }
export interface WorkflowJourney { steps: WorkflowStep[]; more: boolean; }
export interface WorkflowDone { document_type: string; name: string; title: string; state: string; action: string; decision: string; reason: string | null; at: string; }
/** {@code step}: the round seen, sent back with bulk actions; {@code approve}: this step's approve button, or null. */
export interface WorkflowTask { document_type: string; name: string; title: string; state: string; round: number; entered: string; due: string | null; overdue: boolean; step: string; approve: string | null;
  /** Up to three of the document's list columns the user may read, label to value. */
  summary?: Record<string, unknown>; }
/** Filters for My approvals; empty ones are left out. */
export interface PendingFilter { overdue?: boolean; document?: string | null; state?: string | null; q?: string | null; }
export type RequestProblem = 'all' | 'held' | 'overdue' | 'with_maker' | 'no_approver';
/** An open request, for people who manage workflows. */
export interface WorkflowRequest { document_type: string; name: string; title: string; state: string; kind: string; maker: string | null;
  entered: string; due?: string | null; overdue: boolean; held?: string | null; waiting_for: string; no_approver: boolean; }

/** Desk's client for /api/workflow: the same service apps, portals and the assistant use. */
@Injectable({ providedIn: 'root' })
export class WorkflowService {
  private readonly http = inject(HttpClient);
  /** My approvals count for the sidebar badge, such as "3" or "500+"; refreshed after the user acts, never polled; the server counts it again only after a workflow change. */
  readonly count = signal<string | null>(null);

  refreshCount(): void {
    this.pendingCount().subscribe({
      next: result => this.count.set(result.count ? `${result.count}${result.more ? '+' : ''}` : null),
      error: () => undefined
    });
  }

  status(type: string, name: string): Observable<WorkflowStatus | null> {
    return this.http.get<WorkflowStatus | null>(`${BASE}/${enc(type)}/${enc(name)}`, { context: silentHttpContext() });
  }

  /** {@code to}: the person a Reassign gives the step to. */
  act(type: string, name: string, action: string, reason: string | null, expectedStep: string | null, to: string | null = null,
    group: number | null = null): Observable<WorkflowResult> {
    return this.http.post<WorkflowResult>(`${BASE}/${enc(type)}/${enc(name)}/actions`,
      { action, reason, expected_step: expectedStep, to, group }, { headers: { 'Idempotency-Key': randomId() } });
  }

  journey(type: string, name: string, page = 0): Observable<WorkflowJourney> {
    return this.http.get<WorkflowJourney>(`${BASE}/${enc(type)}/${enc(name)}/journey`, { params: { page } });
  }

  pending(limit: number, offset: number, filter: PendingFilter = {}): Observable<WorkflowTask[]> {
    const params: Record<string, string | number | boolean> = { limit, offset, overdue: !!filter.overdue };
    if (filter.document) params['document'] = filter.document;
    if (filter.state) params['state'] = filter.state;
    if (filter.q) params['q'] = filter.q;
    return this.http.get<WorkflowTask[]>(`${BASE}/pending`, { params });
  }

  /** Open requests of the document types the user manages workflows for. */
  requests(problem: RequestProblem, document: string | null, limit: number, offset: number): Observable<WorkflowRequest[]> {
    const params: Record<string, string | number> = { problem, limit, offset };
    if (document) params['document'] = document;
    return this.http.get<WorkflowRequest[]>(`${BASE}/requests`, { params });
  }

  /** The steps of a document type's published workflow, for a step filter. */
  steps(document: string): Observable<string[]> {
    return this.http.get<{ states?: { name: string; kind: string }[] }>(`${BASE}/definitions/${enc(document)}`)
      .pipe(map(definition => (definition.states ?? []).filter(state => state.kind === 'review').map(state => state.name)));
  }

  decided(limit: number, offset: number): Observable<WorkflowDone[]> {
    return this.http.get<WorkflowDone[]>(`${BASE}/decided`, { params: { limit, offset } });
  }

  /** {@code more}: there are more than were counted. */
  pendingCount(): Observable<{ count: number; more: boolean }> {
    return this.http.get<{ count: number; more: boolean }>(`${BASE}/pending/count`, { context: silentHttpContext() });
  }

  /** {@code steps} maps each record to the step the user saw, so one that moved on since is skipped, not decided. */
  actMany(type: string, steps: Record<string, string>, action: string, reason: string | null): Observable<WorkflowResult[]> {
    return this.http.post<WorkflowResult[]>(`${BASE}/actions`, { document_type: type, steps, action, reason },
      { headers: { 'Idempotency-Key': randomId() } });
  }
}

function enc(value: string): string { return encodeURIComponent(value); }
