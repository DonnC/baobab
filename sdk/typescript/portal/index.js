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

  /** The signed-in user's in-app notifications, newest first, with the unread count. Experimental. */
  inbox({ unread, limit, offset } = {}) {
    return this.request('/api/notifications/inbox' + query({ unread, limit, offset }));
  }

  markNotificationRead(name) {
    return this.request(`/api/notifications/inbox/${encodeURIComponent(name)}/read`, { method: 'POST', body: '{}' });
  }

  markAllNotificationsRead() {
    return this.request('/api/notifications/inbox/read-all', { method: 'POST', body: '{}' });
  }

  /** Removes it from the inbox; it stays in the notification log. */
  dismissNotification(name) {
    return this.request(`/api/notifications/inbox/${encodeURIComponent(name)}/dismiss`, { method: 'POST', body: '{}' });
  }

  /** What the signed-in user can mute and has muted. */
  notificationPreferences() {
    return this.request('/api/notifications/preferences');
  }

  /** Replaces what the signed-in user has muted; an empty event or channel type means all. */
  saveNotificationPreferences(muted) {
    return this.request('/api/notifications/preferences', { method: 'PUT', body: JSON.stringify({ muted }) });
  }

  /** Bots the signed-in user can see, by any part of their name, title, description or app, and by document type. */
  bots({ search, document } = {}) {
    return this.#automation('/bots' + query({ search, document }));
  }

  /**
   * Starts a bot as the signed-in user. Without `version`, its latest. A `reference` ({ documentType, name }) needs
   * edit access to that record; the same `key` returns the same run.
   */
  startBot(bot, key, { input = {}, version, reference, parentRun } = {}) {
    const body = { workflow: bot, version, instanceKey: key, input, parentRun };
    if (reference) Object.assign(body, { referenceType: reference.documentType, reference: reference.name });
    return this.#automation('/runs', { method: 'POST', body: JSON.stringify(body) });
  }

  run(id) {
    return this.#automation(`/runs/${encodeURIComponent(id)}`);
  }

  /** Runs newest first, optionally about one record, under one parent run, in one state or of one bot. */
  runs({ reference, parentRun, state, bot, limit } = {}) {
    return this.#automation('/runs' + query({ referenceType: reference?.documentType, reference: reference?.name,
      parentRun, state, workflow: bot, limit }));
  }

  /** `action` is `pause`, `resume` or `stop`; it takes effect at the bot's next safe point. */
  controlRun(id, action) {
    const control = { pause: 'PAUSE', resume: 'RUN', stop: 'STOP' }[action];
    if (!control) throw new Error('Action must be pause, resume or stop');
    return this.#automation(`/runs/${encodeURIComponent(id)}/control/${control}`, { method: 'POST', body: '{}' });
  }

  #automation(path, options = {}) {
    const headers = new Headers(options.headers);
    headers.set('X-Baobab-Automation-Protocol', 'experimental-1');
    return this.request('/api/automation' + path, { ...options, headers });
  }
}

function query(values) {
  const params = new URLSearchParams();
  for (const [key, value] of Object.entries(values)) if (value !== undefined && value !== null && value !== '') params.set(key, String(value));
  const text = params.toString();
  return text ? `?${text}` : '';
}
