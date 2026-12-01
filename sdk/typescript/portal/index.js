/** Framework-owned transport; no Angular dependency and no browser-persisted credentials. */
export class BaobabApiError extends Error {
  constructor(status, details) {
    super(`Baobab request failed (${status})`);
    this.name = 'BaobabApiError';
    this.status = status;
    this.details = details;
  }
}

export class BaobabApi {
  #token = null;
  #expiresAt = 0;
  #identity = null;

  constructor(tenant, baseUrl = typeof document === 'undefined' ? '' :
      (document.querySelector('meta[name="baobab-base-path"]')?.getAttribute('content') ?? '')) {
    this.tenant = tenant;
    this.baseUrl = baseUrl;
  }

  get user() {
    if (this.#expiresAt && this.#expiresAt <= Date.now()) this.clearSession();
    return this.#identity;
  }

  async login(username, password) {
    this.clearSession();
    const result = await this.request('/api/auth/login', {
      method: 'POST', body: JSON.stringify({ username, password }),
    });
    const expiry = Date.parse(result.expiresAt);
    if (!result.accessToken || result.user?.tenantId !== this.tenant || !Number.isFinite(expiry) || expiry <= Date.now()) {
      throw new Error('Invalid Baobab authentication response');
    }
    this.#token = result.accessToken;
    this.#expiresAt = expiry;
    this.#identity = result.user;
    return result.user;
  }

  async logout() {
    try { if (this.#token) await this.request('/api/auth/logout', { method: 'POST' }); }
    finally { this.clearSession(); }
  }

  clearSession() {
    this.#token = null;
    this.#expiresAt = 0;
    this.#identity = null;
  }

  async request(path, options = {}) {
    const endpoint = path.split('?')[0];
    if (!path.startsWith('/api/') || /[\s\\#]/.test(path)
        || endpoint.includes('..') || /%2e|%2f|%5c/i.test(endpoint)) {
      throw new Error('Use a local /api/ endpoint');
    }
    if (this.#expiresAt && this.#expiresAt <= Date.now()) this.clearSession();
    const headers = new Headers(options.headers);
    headers.set('X-Baobab-Tenant', this.tenant);
    // JSON is the default for string payloads. Preserve explicit content types and
    // let the browser set multipart boundaries for an app's FormData uploads.
    if (typeof options.body === 'string' && !headers.has('Content-Type')) headers.set('Content-Type', 'application/json');
    if (this.#token) headers.set('Authorization', `Bearer ${this.#token}`);
    const response = await fetch(this.baseUrl.replace(/\/$/, '') + path, { ...options, headers, credentials: 'omit' });
    if (!response.ok) {
      if (response.status === 401) this.clearSession();
      let details;
      try { details = await response.json(); } catch { details = { message: response.statusText }; }
      throw new BaobabApiError(response.status, details);
    }
    if (response.status === 204) return undefined;
    const body = await response.text();
    return body ? JSON.parse(body) : undefined;
  }

  getDocument(document, name) {
    return this.request(`/api/document/${encodeURIComponent(document)}/${encodeURIComponent(name)}`);
  }

  saveDocument(document, name, data) {
    return this.request(`/api/document/${encodeURIComponent(document)}/${encodeURIComponent(name)}`, {
      method: 'PUT', body: JSON.stringify(data),
    });
  }
}
