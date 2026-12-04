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
  constructor(status: number, details: unknown);
}
export class BaobabApi {
  readonly tenant: string;
  readonly baseUrl: string;
  constructor(tenant: string, baseUrl?: string);
  get user(): BaobabUser | null;
  login(username: string, password: string): Promise<BaobabUser>;
  logout(): Promise<void>;
  clearSession(): void;
  request<T>(path: string, options?: RequestInit): Promise<T>;
  getDocument<T>(document: string, name: string): Promise<T>;
  saveDocument<T>(document: string, name: string, data: Record<string, unknown>): Promise<T>;
  bots(filter?: { search?: string; document?: string }): Promise<BaobabBot[]>;
  startBot(bot: string, key: string, options?: { input?: Record<string, unknown>; version?: string;
    reference?: BaobabRecordReference; parentRun?: string }): Promise<BaobabRun>;
  run(id: string): Promise<BaobabRun>;
  runs(filter?: { reference?: BaobabRecordReference; parentRun?: string; state?: string; bot?: string; limit?: number }): Promise<BaobabRunSummary[]>;
  controlRun(id: string, action: 'pause' | 'resume' | 'stop'): Promise<BaobabRun>;
}
export interface BaobabRecordReference { documentType: string; name: string; }
export interface BaobabBot {
  name: string; version: string; title?: string | null; description?: string | null;
  documents: string[]; runtime: string; app: string; steps: number; triggers: number;
}
export interface BaobabRunSummary {
  id: string; workflow: string; version: string; state: string; node: string; reason: string | null;
  instanceKey: string; createdAt: string; updatedAt: string; revision: number;
  referenceType?: string | null; referenceId?: string | null; parentRun?: string | null;
}
export interface BaobabRun extends Omit<BaobabRunSummary, 'workflow' | 'version'> {
  definition: { name: string; version: string };
  outputs?: Record<string, Record<string, unknown>>; data?: Record<string, unknown>;
}
