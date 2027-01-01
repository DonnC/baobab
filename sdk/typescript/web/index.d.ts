/** Uniform backend identity. App/domain additions belong in metadata. */
export interface BaobabUser {
  id: string;
  username: string;
  email?: string;
  displayName?: string;
  tenantId: string;
  roles: string[];
  metadata: Record<string, unknown>;
}
export class BaobabApiError extends Error {
  readonly status: number;
  readonly details: unknown;
  /** Set when signing in needs one more step; send `factors: { [challenge]: answer }` to `login` again. */
  readonly nextStep: { challenge: string; details: Record<string, unknown> } | null;
  /** The change needs the person to confirm who they are first (code BB-17): call `confirmIdentity()`. */
  readonly needsConfirmation: boolean;
  constructor(status: number, details: unknown);
}
export class BaobabApi {
  readonly tenant: string;
  readonly baseUrl: string;
  /**
   * `session: 'cookie'`: for a portal Baobab serves on Desk's address. It signs in with Desk's HttpOnly session
   * cookie, so a reload stays signed in (`resume`). Otherwise the token is kept in memory and a reload signs in again.
   */
  constructor(tenant: string, baseUrl?: string, options?: { session?: 'memory' | 'cookie' });
  /** With `session: 'cookie'`: the user of the session the browser still has, in any workspace, otherwise null. */
  resume(): Promise<BaobabUser | null>;
  get user(): BaobabUser | null;
  /**
   * Sends the browser to Baobab's confirmation page and back to `returnTo` (this page by default). The session then
   * counts as confirmed for a few minutes; the person does the change again. Needs `session: 'cookie'`.
   */
  confirmIdentity(options?: { returnTo?: string }): void;
  login(username: string, password: string, factors?: Record<string, string>): Promise<BaobabUser>;
  forgotPassword(email: string): Promise<void>;
  resetPassword(token: string, password: string): Promise<void>;
  /** Leaves for Baobab's sign-in page; `finishSignIn` completes it when the browser comes back. */
  signInWithBaobab(options: { clientId: string; scope?: string; redirectUri?: string; returnTo?: string }): Promise<void>;
  /** The user when the portal was opened by a finished sign-in, otherwise null. */
  finishSignIn(): Promise<BaobabUser | null>;
  logout(): Promise<void>;
  clearSession(): void;
  request<T>(path: string, options?: RequestInit): Promise<T>;
  getDocument<T>(document: string, name: string): Promise<T>;
  /** Where the signed-in person's long work stands; 404 when it is unknown, over a day old or someone else's. */
  getProgress(key: string): Promise<{ key: string; state: 'RUNNING' | 'DONE' | 'FAILED'; done: number; total: number;
    percent: number; message: string; updatedAt: string }>;
  /** Creates a record; send the same `idempotencyKey` when retrying so the server makes it once. */
  createDocument<T>(document: string, data: Record<string, unknown>, options?: { idempotencyKey?: string }): Promise<T>;
  saveDocument<T>(document: string, name: string, data: Record<string, unknown>): Promise<T>;
  workflowStatus(document: string, name: string): Promise<BaobabWorkflowStatus | null>;
  /** Where a record stands, whatever its workflow calls its states. Works for documents without a workflow too. */
  stage(document: string, name: string): Promise<BaobabStage>;
  workflowAct(document: string, name: string, action: string,
    options?: { reason?: string; expectedStep?: string; to?: string; group?: number; idempotencyKey?: string }): Promise<BaobabWorkflowResult>;
  workflowJourney(document: string, name: string, page?: number): Promise<Record<string, unknown>>;
  workflowPreview(document: string, values?: Record<string, unknown>): Promise<Record<string, unknown>>;
  workflowPending(filter?: { document?: string; overdue?: boolean; limit?: number; offset?: number }): Promise<Record<string, unknown>[]>;
  workflowDecided(filter?: { limit?: number; offset?: number }): Promise<Record<string, unknown>[]>;
  inbox(filter?: { unread?: boolean; announcements?: boolean; limit?: number; offset?: number }): Promise<BaobabInbox>;
  /** Announcements to show now as banners: the newest three, warnings first, and how many in all. */
  banners(): Promise<{ items: BaobabInboxItem[]; count: number }>;
  /** Pop-ups to show now, one after another: up to three, warnings first. */
  dialogs(): Promise<{ items: BaobabInboxItem[] }>;
  /** Puts a pop-up off for a few hours. */
  remindLater(name: string): Promise<BaobabInboxItem>;
  /** Confirms the user read a pop-up that needs acknowledgement. */
  acknowledgeNotification(name: string): Promise<BaobabInboxItem>;
  markNotificationRead(name: string): Promise<BaobabInboxItem>;
  markAllNotificationsRead(): Promise<{ marked: number }>;
  dismissNotification(name: string): Promise<void>;
  notificationPreferences(): Promise<BaobabNotificationPreferences>;
  saveNotificationPreferences(muted: BaobabMutedNotification[]): Promise<BaobabNotificationPreferences>;
  bots(filter?: { search?: string; document?: string }): Promise<BaobabBot[]>;
  startBot(bot: string, options?: { input?: Record<string, unknown>; record?: BaobabRecordReference; key?: string }): Promise<BaobabBotRunView>;
  run(id: string): Promise<BaobabBotRun>;
  runs(filter?: { record?: BaobabRecordReference; bot?: string; state?: string; limit?: number }): Promise<BaobabBotRun[]>;
  runSteps(id: string, options?: { limit?: number }): Promise<BaobabBotRunStep[]>;
  controlRun(id: string, command: 'pause' | 'resume' | 'stop' | 'try-again' | 'signal',
    options?: { signal?: string; data?: Record<string, unknown> }): Promise<BaobabBotRunView>;
}
export interface BaobabRecordReference { documentType: string; name: string; }
export interface BaobabBot {
  name: string; label: string | null; description: string | null; app: string; state: string;
  documents: string[]; uses: string[];
}
/** What start and the commands answer. */
export interface BaobabBotRunView {
  id: string; bot: string; state: string; reason: string | null; reference_type: string | null; reference_name: string | null;
  parent_run: string | null; input: Record<string, unknown>; result: Record<string, unknown>;
  started: string | null; finished: string | null; timed_out: boolean;
}
export interface BaobabBotRun {
  id: string; state: string; reason: string | null; key: string | null; referenceType: string | null; referenceName: string | null;
  waitingFor: string | null; progress: { done: number; total: number }; startedAt: string | null; finishedAt: string | null;
  input?: Record<string, unknown>; result?: Record<string, unknown>;
}
export interface BaobabBotRunStep {
  seq: number; step: string; status: string; tries: number; note: string | null; startedAt: string | null; finishedAt: string | null;
}
export interface BaobabInboxItem {
  name: string; title: string | null; message: string | null; link: string | null;
  document_type: string | null; document: string | null; category: string | null; priority: string | null;
  read: boolean; created_at: string;
  /** "banner" or "dialog" (a pop-up) for an announcement, which shows until show_until. */
  display?: string; show_until?: string;
  /** A pop-up's formatted message (simple formatting only), its one button, and whether it must be confirmed. */
  body?: string; action_label?: string; needs_acknowledgement?: boolean; acknowledged_at?: string | null; remind_at?: string;
}
export interface BaobabInbox { items: BaobabInboxItem[]; unread: number; }
/** An empty event means every event; an empty channel type, every channel. */
export interface BaobabWorkflowAction { action: string; decision: 'approve' | 'reject' | 'return' | 'move'; reason: boolean; help: string | null; }
export interface BaobabWorkflowStatus {
  workflow: string; state: string; kind: string; status: string; outcome: string | null; step: string | null;
  revision: number; due: string | null; help: string | null; why: string | null;
  /** How the signed-in user takes part: approver, delegate, maker or none. */
  my_part: string;
  needed: { who: string; done: number; need: number }[];
  actions: BaobabWorkflowAction[];
  returned: { by: string; reason: string } | null;
  held: { since: string; reason: string; by: string } | null;
  on_behalf_of: string | null;
  manage: string[];
  [key: string]: unknown;
}
export interface BaobabWorkflowResult { state: string; moved: boolean; message?: string | null; [key: string]: unknown; }
export interface BaobabMutedNotification { event: string; channel_type: string; }
export interface BaobabNotificationPreferences {
  events: { name: string; label: string; mandatory: boolean }[];
  channel_types: string[];
  muted: BaobabMutedNotification[];
}

/** Where a record stands in the framework's words. */
export interface BaobabStage {
  progress: 'none' | 'draft' | 'in_review' | 'returned' | 'approved' | 'rejected' | 'done';
  /** The workflow state's own name; null without a workflow. */
  state: string | null;
  /** Whether its document has submit, cancel and amend. */
  final_document: boolean;
  /** 0 draft, 1 submitted, 2 cancelled. */
  docstatus: 0 | 1 | 2;
  /** An amended copy of a cancelled record. */
  amendment: boolean;
}
