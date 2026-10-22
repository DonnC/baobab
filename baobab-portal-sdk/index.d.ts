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
}
