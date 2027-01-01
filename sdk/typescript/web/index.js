/** One sign-in on its way: what the answer must match. No credential is kept in the browser's storage. */
const SIGN_IN = 'baobab.sign-in';

/** Framework-owned transport; no Angular dependency and no browser-persisted credentials. */
export class BaobabApiError extends Error {
  constructor(status, details) {
    super(`Baobab request failed (${status})`);
    this.name = 'BaobabApiError';
    this.status = status;
    this.details = details;
  }

  /**
   * When signing in needs one more step (a code, for example): `{ challenge, details }`, where `challenge` names the
   * answer to send back as a factor. Otherwise null.
   */
  get nextStep() {
    const d = this.details;
    return this.status === 401 && d && d.reason === 'NEXT_STEP' ? { challenge: d.challenge, details: d.details ?? {} } : null;
  }

  /** The change needs the person to confirm who they are first: call `confirmIdentity()`, then let them do it again. */
  get needsConfirmation() {
    return this.status === 403 && this.details?.code === 'BB-17';
  }
}

export class BaobabApi {
  #token = null;
  #expiresAt = 0;
  #identity = null;
  #single = false;
  #clientId = null;
  #cookie = false;
  /** Changes whenever the session ends or a new one starts; a request only affects the session it was sent in. */
  #generation = 0;

  /**
   * `session: 'cookie'` is for a portal Baobab serves itself, on Desk's address: it signs in with Desk's HttpOnly
   * session cookie, so a reload or a new tab stays signed in (`resume`). Scripts still never hold the credential.
   * Otherwise the token is kept in memory only, and a reload signs in again.
   */
  constructor(tenant, baseUrl = typeof document === 'undefined' ? '' :
      (document.querySelector('meta[name="baobab-base-path"]')?.getAttribute('content') ?? ''), options = {}) {
    this.tenant = tenant;
    this.baseUrl = baseUrl;
    this.#cookie = options.session === 'cookie';
  }

  get user() {
    if (this.#expiresAt && this.#expiresAt <= Date.now()) this.clearSession();
    return this.#identity;
  }

  /**
   * Signs in. When the sign-in needs another step it throws a `BaobabApiError` whose `nextStep.challenge` names the
   * answer; call again with `factors` such as `{ [nextStep.challenge]: code }`.
   */
  async login(username, password, factors) {
    this.clearSession();
    const generation = this.#generation;
    const result = await this.request('/api/auth/login', {
      method: 'POST', body: JSON.stringify(factors ? { username, password, factors } : { username, password }),
    });
    const expiry = Date.parse(result.expiresAt);
    if (result.user?.tenantId !== this.tenant || (!this.#cookie && (!result.accessToken || !Number.isFinite(expiry) || expiry <= Date.now()))) {
      throw new Error('Invalid Baobab authentication response');
    }
    // Signed out, or signed in again, while this answer was on its way: it must not bring this sign-in back,
    // and the session the server just made for it is ended rather than left valid until it expires.
    if (generation !== this.#generation) {
      await this.#endReplaced(result);
      throw new Error('The sign-in was replaced before it finished');
    }
    this.#generation++;
    // With the session cookie the server keeps the session alive while it is used, and answers 401 when it ends.
    if (!this.#cookie) {
      this.#token = result.accessToken;
      this.#expiresAt = expiry;
    }
    this.#identity = result.user;
    return result.user;
  }

  /** Emails a one-time link to choose a new password, when the address has a Baobab password. Says nothing either way. */
  async forgotPassword(email) {
    await this.request('/api/auth/password/forgot', { method: 'POST', body: JSON.stringify({ email }) });
  }

  /** Sets a new password with the `token` from that link (its `token` query parameter). */
  async resetPassword(token, password) {
    await this.request('/api/auth/password/reset', { method: 'POST', body: JSON.stringify({ token, password }) });
  }

  /** With `session: 'cookie'`: the user of the session the browser still has, in any workspace, otherwise null. */
  async resume() {
    if (!this.#cookie) return null;
    try {
      const generation = this.#generation;
      const user = await this.request('/api/auth/me', { tenant: false });
      if (!user?.tenantId || generation !== this.#generation) return null;
      this.tenant = user.tenantId;
      this.#identity = user;
      return user;
    } catch (error) {
      if (error instanceof BaobabApiError && (error.status === 401 || error.status === 403)) return null;
      throw error;
    }
  }

  /**
   * Sends the browser to Baobab's own sign-in page. It comes back to `redirectUri`, where `finishSignIn` completes it
   * and returns the browser to `returnTo` (the page it left from, by default). `clientId` is a Connected App of type
   * Browser or mobile that lists that address. Without `api` in `scope`, the portal learns who signed in (from
   * `/userinfo`) but cannot call the API. Sign-ins started in several tabs at once are kept apart by their state.
   */
  async signInWithBaobab({ clientId, scope = 'openid profile email api', redirectUri = location.origin + location.pathname,
      returnTo = location.pathname + location.search + location.hash }) {
    const verifier = random(), state = random();
    const digest = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(verifier));
    const back = typeof returnTo === 'string' && returnTo.startsWith('/') && !returnTo.startsWith('//') ? returnTo : location.pathname;
    sessionStorage.setItem(SIGN_IN + ':' + state, JSON.stringify({ verifier, state, clientId, redirectUri, tenant: this.tenant,
      returnTo: back, api: scope.split(/\s+/).includes('api') }));
    location.assign(this.baseUrl.replace(/\/$/, '') + '/oauth2/authorize' + query({ response_type: 'code', client_id: clientId,
      redirect_uri: redirectUri, scope, state, code_challenge: base64url(new Uint8Array(digest)), code_challenge_method: 'S256' }));
  }

  /**
   * Sends the browser to Baobab's confirmation page, where the person enters their password away from the portal's
   * own scripts, and back to `returnTo` (this page by default). Their session then counts as confirmed for the few
   * minutes System Settings allows; they do the change again. Needs Desk's session: `session: 'cookie'`.
   */
  confirmIdentity({ returnTo = location.pathname + location.search + location.hash } = {}) {
    const back = typeof returnTo === 'string' && returnTo.startsWith('/') && !returnTo.startsWith('//') ? returnTo : location.pathname;
    location.assign(this.baseUrl.replace(/\/$/, '') + '/desk-ui/confirm' + query({ back }));
  }

  /** Call when the portal opens: the user when it was opened by a finished sign-in, otherwise null. */
  async finishSignIn() {
    const answer = new URLSearchParams(location.search);
    const key = SIGN_IN + ':' + (answer.get('state') ?? '');
    const started = answer.get('state') ? JSON.parse(sessionStorage.getItem(key) ?? 'null') : null;
    if (!started || answer.get('state') !== started.state) return null;
    sessionStorage.removeItem(key);
    history.replaceState(history.state, '', started.returnTo ?? location.pathname + location.hash);
    if (answer.has('error')) {
      if (answer.get('error') === 'access_denied') return null;
      throw new Error(answer.get('error_description') ?? answer.get('error'));
    }
    const response = await fetch(this.baseUrl.replace(/\/$/, '') + '/oauth2/token', { method: 'POST', credentials: 'omit',
      body: new URLSearchParams({ grant_type: 'authorization_code', code: answer.get('code') ?? '', client_id: started.clientId,
        redirect_uri: started.redirectUri, code_verifier: started.verifier }) });
    const tokens = await response.json().catch(() => ({}));
    if (!response.ok || !tokens.access_token) throw new BaobabApiError(response.status, tokens);
    this.clearSession();
    this.#generation++;
    this.tenant = started.tenant;
    this.#token = tokens.access_token;
    this.#expiresAt = Date.now() + tokens.expires_in * 1000;
    this.#single = true;
    this.#clientId = started.clientId;
    if (started.api === false) {
      // No API: who signed in comes from /userinfo, with the claims the app may see.
      const info = await fetch(this.baseUrl.replace(/\/$/, '') + '/userinfo', { credentials: 'omit',
        headers: { Authorization: 'Bearer ' + this.#token } });
      const claims = await info.json().catch(() => ({}));
      if (!info.ok) throw new BaobabApiError(info.status, claims);
      this.#identity = { id: claims.sub, username: claims.preferred_username ?? claims.email ?? claims.sub,
        email: claims.email ?? null, displayName: claims.name ?? null, tenantId: claims.tenant ?? started.tenant,
        roles: claims.roles ?? [] };
      return this.#identity;
    }
    this.#identity = await this.request('/api/auth/me');
    return this.#identity;
  }

  /**
   * Forgets this portal's sign-in. After `signInWithBaobab` its token is revoked, so it stops working at once; the person
   * stays signed in to Baobab itself.
   */
  async logout() {
    try {
      if (this.#single && this.#token && this.#clientId) {
        await fetch(this.baseUrl.replace(/\/$/, '') + '/oauth2/revoke', { method: 'POST', credentials: 'omit',
          body: new URLSearchParams({ token: this.#token, token_type_hint: 'access_token', client_id: this.#clientId }) }).catch(() => {});
      } else if ((this.#token || this.#cookie) && !this.#single) await this.request('/api/auth/logout', { method: 'POST' });
    }
    finally { this.clearSession(); }
  }

  /**
   * Ends the session of a sign-in that answered after it was replaced. A token is ended with that token only, never
   * the current one. A session cookie is ended only when nobody is signed in here now, since the cookie the browser
   * holds may belong to a newer sign-in. Waits at most five seconds and never changes who is signed in.
   */
  async #endReplaced(result) {
    if (!this.#cookie && !result.accessToken) return;
    if (this.#cookie && this.#identity) return;
    const headers = new Headers({ 'X-Baobab-Tenant': this.tenant });
    if (!this.#cookie) headers.set('Authorization', `Bearer ${result.accessToken}`);
    else {
      const csrf = typeof document === 'undefined' ? '' : document.cookie.split('; ').find(item => item.startsWith('XSRF-TOKEN='));
      if (csrf) headers.set('X-XSRF-TOKEN', decodeURIComponent(csrf.slice('XSRF-TOKEN='.length)));
    }
    try {
      await fetch(this.baseUrl.replace(/\/$/, '') + '/api/auth/logout', { method: 'POST', headers,
        credentials: this.#cookie ? 'same-origin' : 'omit', signal: AbortSignal.timeout(5000) });
    } catch { /* The session still ends at its expiry. */ }
  }

  clearSession() {
    this.#generation++;
    this.#token = null;
    this.#expiresAt = 0;
    this.#identity = null;
    this.#single = false;
    this.#clientId = null;
  }

  async request(path, options = {}) {
    const endpoint = path.split('?')[0];
    if (!path.startsWith('/api/') || /[\s\\#]/.test(path)
        || endpoint.includes('..') || /%2e|%2f|%5c/i.test(endpoint)) {
      throw new Error('Use a local /api/ endpoint');
    }
    if (this.#expiresAt && this.#expiresAt <= Date.now()) this.clearSession();
    const { tenant = true, ...init } = options;
    options = init;
    const headers = new Headers(options.headers);
    if (tenant) headers.set('X-Baobab-Tenant', this.tenant);
    // JSON is the default for string payloads. Preserve explicit content types and
    // let the browser set multipart boundaries for an app's FormData uploads.
    if (typeof options.body === 'string' && !headers.has('Content-Type')) headers.set('Content-Type', 'application/json');
    if (this.#token) headers.set('Authorization', `Bearer ${this.#token}`);
    // The session cookie needs Spring's CSRF token on changes, as Desk sends it.
    const method = (options.method ?? 'GET').toUpperCase();
    if (this.#cookie && !this.#token && !['GET', 'HEAD', 'OPTIONS'].includes(method)) {
      const csrf = typeof document === 'undefined' ? '' : document.cookie.split('; ').find(item => item.startsWith('XSRF-TOKEN='));
      if (csrf) headers.set('X-XSRF-TOKEN', decodeURIComponent(csrf.slice('XSRF-TOKEN='.length)));
    }
    const generation = this.#generation;
    const response = await fetch(this.baseUrl.replace(/\/$/, '') + path,
      { ...options, headers, credentials: this.#cookie ? 'same-origin' : 'omit' });
    if (!response.ok) {
      // Only the session the request was sent in ends; a 401 to a request from before a new sign-in leaves it alone.
      if (response.status === 401 && generation === this.#generation) this.clearSession();
      let details;
      try { details = await response.json(); } catch { details = { detail: response.statusText }; }
      throw new BaobabApiError(response.status, details);
    }
    if (response.status === 204) return undefined;
    const body = await response.text();
    return body ? JSON.parse(body) : undefined;
  }

  getDocument(document, name) {
    return this.request(`/api/document/${encodeURIComponent(document)}/${encodeURIComponent(name)}`);
  }

  /** Where the signed-in person's long work stands (an import, a report), by the key the server gave it. */
  getProgress(key) {
    return this.request(`/api/progress/${encodeURIComponent(key)}`);
  }

  /**
   * Creates a record. Pass an `idempotencyKey` (say `crypto.randomUUID()`, made once per thing the person creates) and
   * send it again when retrying after a timeout: the server makes one record and answers the retry with the first
   * answer. Without a key a retry may create a second record.
   */
  createDocument(document, data, { idempotencyKey } = {}) {
    return this.request(`/api/document/${encodeURIComponent(document)}`, {
      method: 'POST', body: JSON.stringify(data),
      headers: idempotencyKey ? { 'Idempotency-Key': idempotencyKey } : undefined,
    });
  }

  saveDocument(document, name, data) {
    return this.request(`/api/document/${encodeURIComponent(document)}/${encodeURIComponent(name)}`, {
      method: 'PUT', body: JSON.stringify(data),
    });
  }

  /** Where a record is in its workflow and what the signed-in user may do; null when its document has no workflow. */
  async workflowStatus(document, name) {
    return (await this.request(`/api/workflow/${encodeURIComponent(document)}/${encodeURIComponent(name)}`)) ?? null;
  }

  /**
   * Where a record stands, whatever its workflow calls its states: `{ progress, state, final_document, docstatus,
   * amendment }`. `progress` is none, draft, in_review, returned, approved, rejected or done.
   */
  stage(document, name) {
    return this.request(`/api/workflow/${encodeURIComponent(document)}/${encodeURIComponent(name)}/stage`);
  }

  /**
   * Takes a workflow action as the signed-in user, through the same checks as Desk's buttons. Pass the step the user
   * saw (`expectedStep`, from the status) so an action on a step someone else already moved is refused, not repeated.
   */
  workflowAct(document, name, action, { reason, expectedStep, to, group, idempotencyKey } = {}) {
    return this.request(`/api/workflow/${encodeURIComponent(document)}/${encodeURIComponent(name)}/actions`, {
      method: 'POST', body: JSON.stringify({ action, reason: reason ?? null, expected_step: expectedStep ?? null, to: to ?? null, group: group ?? null }),
      headers: idempotencyKey ? { 'Idempotency-Key': idempotencyKey } : undefined,
    });
  }

  /** Who decided what on a record, newest first, a page at a time. */
  workflowJourney(document, name, page = 0) {
    return this.request(`/api/workflow/${encodeURIComponent(document)}/${encodeURIComponent(name)}/journey` + query({ page }));
  }

  /** The path a record with these values would take; touches no record. */
  workflowPreview(document, values = {}) {
    return this.request(`/api/workflow/${encodeURIComponent(document)}/preview`, { method: 'POST', body: JSON.stringify(values) });
  }

  /** Requests waiting for the signed-in user's decision, overdue first. */
  workflowPending({ document, overdue, limit, offset } = {}) {
    return this.request('/api/workflow/pending' + query({ document, overdue, limit, offset }));
  }

  /** The signed-in user's own decisions, newest first. */
  workflowDecided({ limit, offset } = {}) {
    return this.request('/api/workflow/decided' + query({ limit, offset }));
  }

  /** The signed-in user's in-app notifications, newest first, with the unread count. Experimental. */
  inbox({ unread, announcements, limit, offset } = {}) {
    return this.request('/api/notifications/inbox' + query({ unread, announcements, limit, offset }));
  }

  /** The announcements to show now as banners: the newest three, warnings first, and how many in all. Close one with markNotificationRead. */
  banners() {
    return this.request('/api/notifications/banners');
  }

  /** Pop-ups to show now, one after another: up to three, warnings first. Close with markNotificationRead. */
  dialogs() {
    return this.request('/api/notifications/dialogs');
  }

  /** Puts a pop-up off for a few hours; it stays in the inbox. */
  remindLater(name) {
    return this.request(`/api/notifications/inbox/${encodeURIComponent(name)}/remind-later`, { method: 'POST', body: '{}' });
  }

  /** Confirms the user read a pop-up that needs acknowledgement. */
  acknowledgeNotification(name) {
    return this.request(`/api/notifications/inbox/${encodeURIComponent(name)}/acknowledge`, { method: 'POST', body: '{}' });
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

  /**
   * Bots the signed-in user can see, by any part of their name, label, description or app, and by document type. A
   * site has a bounded number of bots: they are read as Bot documents and matched here.
   */
  async bots({ search, document } = {}) {
    const text = (search ?? '').toLowerCase();
    const rows = await this.request('/api/document/Bot?limit=1000&order_by=bot_name&order=asc');
    return rows.map(toBot).filter(bot => (!text || [bot.name, bot.label, bot.description, bot.app].some(v => v?.toLowerCase().includes(text)))
      && (!document || bot.documents.includes(document)));
  }

  /**
   * Starts a bot as the signed-in user, who needs the "start" permission on Bot. A `record` ({ documentType, name })
   * must be one they can read. While a run with the same `key` is unfinished, that run comes back.
   */
  startBot(bot, { input, record, key } = {}) {
    const body = { input: input ?? {}, key, reference_type: record?.documentType, reference_name: record?.name };
    return this.request(`/api/bots/${encodeURIComponent(bot)}/runs`, { method: 'POST', body: JSON.stringify(body) });
  }

  /** One run, read as the BotRun document. */
  async run(id) {
    return toRun(await this.request(`/api/document/BotRun/${encodeURIComponent(id)}`));
  }

  /** Runs newest first, optionally about one record, of one bot or in one state. */
  async runs({ record, bot, state, limit = 20 } = {}) {
    const filters = [];
    if (record) filters.push(['reference_type', '=', record.documentType], ['reference_name', '=', record.name]);
    // A link holds the linked record's id.
    if (bot) filters.push(['bot', '=', (await this.request(`/api/document/Bot/${encodeURIComponent(bot)}`)).id]);
    if (state) filters.push(['state', '=', state]);
    const rows = await this.request('/api/document/BotRun' + query({ limit, order_by: 'created_at', order: 'desc',
      filters: filters.length ? JSON.stringify(filters) : undefined }));
    return rows.map(toRun);
  }

  /** A run's steps in order, for a live view. */
  async runSteps(id, { limit = 200 } = {}) {
    const run = await this.request(`/api/document/BotRun/${encodeURIComponent(id)}`);
    const rows = await this.request('/api/document/BotRunStep' + query({ limit, order_by: 'seq', order: 'asc',
      filters: JSON.stringify([['run', '=', run.id]]) }));
    return rows.map(row => ({ seq: Number(row.seq ?? 0), step: String(row.step ?? ''), status: String(row.status ?? ''),
      tries: Number(row.tries ?? 0), note: row.note ?? null, startedAt: row.started_at ?? null, finishedAt: row.finished_at ?? null }));
  }

  /** `command` is pause, resume, stop, try-again or signal; a signal takes `signal` and optional `data`. */
  async controlRun(id, command, { signal, data } = {}) {
    if (!['pause', 'resume', 'stop', 'try-again', 'signal'].includes(command)) throw new Error('Command must be pause, resume, stop, try-again or signal');
    return this.request(`/api/bots/runs/${encodeURIComponent(id)}/commands`, { method: 'POST',
      body: JSON.stringify({ command, signal, data }) });
  }
}

function list(value) {
  return String(value ?? '').split(/,\s*/).filter(Boolean);
}

function toBot(row) {
  return { name: String(row.bot_name), label: row.label ?? null, description: row.description ?? null, app: String(row.app ?? ''),
    state: String(row.state ?? ''), documents: list(row.documents), uses: list(row.uses) };
}

function toRun(row) {
  const parse = value => { if (typeof value !== 'string' || !value) return value ?? undefined; try { return JSON.parse(value); } catch { return undefined; } };
  return { id: String(row.name), state: String(row.state), reason: row.reason ?? null, key: row.run_key ?? null,
    referenceType: row.reference_type ?? null, referenceName: row.reference_name ?? null, waitingFor: row.waiting_for ?? null,
    progress: { done: Number(row.progress_done ?? 0), total: Number(row.progress_total ?? 0) },
    startedAt: row.started_at ?? null, finishedAt: row.finished_at ?? null, input: parse(row.input), result: parse(row.result) };
}

function query(values) {
  const params = new URLSearchParams();
  for (const [key, value] of Object.entries(values)) if (value !== undefined && value !== null && value !== '') params.set(key, String(value));
  const text = params.toString();
  return text ? `?${text}` : '';
}

function random() {
  return base64url(crypto.getRandomValues(new Uint8Array(32)));
}

function base64url(bytes) {
  return btoa(String.fromCharCode(...bytes)).replaceAll('+', '-').replaceAll('/', '_').replaceAll('=', '');
}
