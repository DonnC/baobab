const { test, before } = require('node:test');
const assert = require('node:assert/strict');
let BaobabApi, BaobabApiError;
before(async () => ({ BaobabApi, BaobabApiError } = await import('./index.js')));

test('shared SDK inherits the deployment mount but permits an explicit override', async () => {
  global.document = {querySelector: () => ({getAttribute: () => '/baobab'})};
  try {
    const api = new BaobabApi('default');
    assert.equal(api.baseUrl, '/baobab');
    assert.equal(new BaobabApi('default', '').baseUrl, '');
    global.fetch = async (url) => {
      assert.equal(url, '/baobab/api/document/Task');
      return new Response('{}');
    };
    await api.request('/api/document/Task');
  } finally { delete global.document; }
});

test('login preserves extensible identity and sends scoped bearer credentials', async () => {
  const api = new BaobabApi('tenant-test');
  const user = { id: '1', username: 'customer', tenantId: 'tenant-test', roles: ['Customer'], metadata: { customerId: 'C1' } };
  global.fetch = async (url, options) => {
    assert.equal(options.headers.get('X-Baobab-Tenant'), 'tenant-test');
    assert.equal(options.credentials, 'omit');
    if (url === '/api/auth/login') {
      assert.equal(options.headers.get('Authorization'), null);
      return new Response(JSON.stringify({ accessToken: 'session', expiresAt: new Date(Date.now() + 60000).toISOString(), user }));
    }
    assert.equal(options.headers.get('Authorization'), 'Bearer session');
    return new Response(JSON.stringify({ name: 'request-1' }));
  };
  assert.deepEqual(await api.login('customer', 'password'), user);
  assert.deepEqual(api.user.metadata, { customerId: 'C1' });
  assert.deepEqual(await api.getDocument('Request', 'request-1'), { name: 'request-1' });
  assert.deepEqual(await api.request('/api/customer/summary?q=two+words&returnUrl=https%3A%2F%2Fexample.com'), { name: 'request-1' });
  await assert.rejects(api.request('https://evil.invalid/api/steal'));
  await assert.rejects(api.request('/api/../secret'));
});

test('rejects tenant-mismatched auth and clears expired/rejected sessions', async () => {
  const api = new BaobabApi('tenant-test');
  global.fetch = async () => new Response(JSON.stringify({ accessToken: 'wrong', expiresAt: new Date(Date.now() + 60000).toISOString(), user: { tenantId: 'other' } }));
  await assert.rejects(api.login('customer', 'password'));
  assert.equal(api.user, null);
  global.fetch = async () => new Response(JSON.stringify({ detail: 'unauthorized' }), { status: 401 });
  await assert.rejects(api.request('/api/document/User'), error => error instanceof BaobabApiError && error.status === 401);
  assert.equal(api.user, null);
});

test('custom API calls preserve explicit headers and multipart upload boundaries', async () => {
  const api = new BaobabApi('tenant-test');
  const form = new FormData();
  form.append('file', new Blob(['synthetic']), 'example.txt');
  global.fetch = async (url, options) => {
    assert.equal(url, '/api/custom/upload');
    assert.equal(options.headers.get('Content-Type'), null);
    assert.equal(options.headers.get('X-Request-Purpose'), 'demo');
    assert.equal(options.body, form);
    return new Response(null, {status:204});
  };
  assert.equal(await api.request('/api/custom/upload', {method:'POST', body:form, headers:{'X-Request-Purpose':'demo'}}), undefined);
});

test('portals find, start and follow bots with the signed-in session', async () => {
  const api = new BaobabApi('default', '');
  const calls = [];
  global.fetch = async (url, options) => {
    calls.push({ url, method: options.method ?? 'GET', tenant: options.headers.get('X-Baobab-Tenant'), body: options.body });
    const bot = { id: 'bot-id', bot_name: 'invoice-bot', label: 'Invoice bot', documents: 'Invoice, Order', uses: 'billing-site', app: 'billing', state: 'On' };
    const run = { id: 'run-id', name: 'BR-1', state: 'Waiting', run_key: 'k1', reference_type: 'Invoice', reference_name: 'INV-001', result: '{"x":1}' };
    const step = { seq: 1, step: 'open', status: 'Done', tries: 1 };
    const answer = url.startsWith('/api/document/Bot?') ? [bot] : url.startsWith('/api/document/Bot/') ? bot
      : url.startsWith('/api/document/BotRun/') ? run : url.startsWith('/api/document/BotRun?') ? [run]
      : url.startsWith('/api/document/BotRunStep') ? [step] : { id: 'BR-1', state: 'Queued' };
    return new Response(JSON.stringify(answer));
  };
  const bots = await api.bots({ search: 'invoice', document: 'Invoice' });
  assert.deepEqual(bots.map(b => [b.name, b.documents, b.uses]), [['invoice-bot', ['Invoice', 'Order'], ['billing-site']]]);
  assert.deepEqual(await api.bots({ document: 'Payment' }), []);
  assert.equal((await api.startBot('invoice-bot', { key: 'k1', record: { documentType: 'Invoice', name: 'INV-001' } })).state, 'Queued');
  const runs = await api.runs({ record: { documentType: 'Invoice', name: 'INV-001' }, bot: 'invoice-bot', state: 'Waiting' });
  assert.equal(runs[0].key, 'k1');
  assert.deepEqual((await api.run('BR-1')).result, { x: 1 });
  assert.deepEqual((await api.runSteps('BR-1')).map(s => s.step), ['open']);
  await api.controlRun('BR-1', 'signal', { signal: 'approved', data: { by: 'me' } });
  await assert.rejects(() => api.controlRun('BR-1', 'explode'));
  const filters = JSON.stringify([['reference_type', '=', 'Invoice'], ['reference_name', '=', 'INV-001'], ['bot', '=', 'bot-id'], ['state', '=', 'Waiting']]);
  assert.deepEqual(calls.map(c => `${c.method} ${c.url}`), [
    'GET /api/document/Bot?limit=1000&order_by=bot_name&order=asc',
    'GET /api/document/Bot?limit=1000&order_by=bot_name&order=asc',
    'POST /api/bots/invoice-bot/runs',
    'GET /api/document/Bot/invoice-bot',
    'GET /api/document/BotRun?' + new URLSearchParams({ limit: '20', order_by: 'created_at', order: 'desc', filters }),
    'GET /api/document/BotRun/BR-1',
    'GET /api/document/BotRun/BR-1',
    'GET /api/document/BotRunStep?' + new URLSearchParams({ limit: '200', order_by: 'seq', order: 'asc', filters: JSON.stringify([['run', '=', 'run-id']]) }),
    'POST /api/bots/runs/BR-1/commands']);
  assert.ok(calls.every(c => c.tenant === 'default'));
  assert.deepEqual(JSON.parse(calls[2].body), { input: {}, key: 'k1', reference_type: 'Invoice', reference_name: 'INV-001' });
  assert.deepEqual(JSON.parse(calls[8].body), { command: 'signal', signal: 'approved', data: { by: 'me' } });
});

test('inbox and notification preferences use the notification endpoints', async () => {
  const calls = [];
  global.fetch = async (url, options) => {
    calls.push([url, options.method || 'GET', options.body]);
    return new Response(url.endsWith('/dismiss') ? null : '{"items":[],"unread":0}', { status: url.endsWith('/dismiss') ? 204 : 200 });
  };
  const api = new BaobabApi('default', '');
  assert.deepEqual(await api.inbox({ unread: true, limit: 10 }), { items: [], unread: 0 });
  await api.markNotificationRead('n2');
  assert.equal(await api.dismissNotification('n1'), undefined);
  await api.saveNotificationPreferences([{ event: '', channel_type: 'email' }]);
  await api.banners();
  await api.inbox({ announcements: true });
  await api.dialogs();
  await api.remindLater('n3');
  await api.acknowledgeNotification('n3');
  assert.deepEqual(calls, [
    ['/api/notifications/inbox?unread=true&limit=10', 'GET', undefined],
    ['/api/notifications/inbox/n2/read', 'POST', '{}'],
    ['/api/notifications/inbox/n1/dismiss', 'POST', '{}'],
    ['/api/notifications/preferences', 'PUT', '{"muted":[{"event":"","channel_type":"email"}]}'],
    ['/api/notifications/banners', 'GET', undefined],
    ['/api/notifications/inbox?announcements=true', 'GET', undefined],
    ['/api/notifications/dialogs', 'GET', undefined],
    ['/api/notifications/inbox/n3/remind-later', 'POST', '{}'],
    ['/api/notifications/inbox/n3/acknowledge', 'POST', '{}'],
  ]);
});

test('signs in on Baobab with PKCE and keeps no credential in the browser', async () => {
  const store = new Map();
  let left;
  global.sessionStorage = { getItem: key => store.get(key) ?? null, setItem: (key, value) => store.set(key, value), removeItem: key => store.delete(key) };
  global.history = { state: null, replaceState: (_state, _title, url) => { global.location.search = ''; assert.equal(url, '/portal/#/orders'); } };
  global.location = { origin: 'https://portal.example', pathname: '/portal/', search: '', hash: '#/orders', assign: url => { left = new URL(url); } };
  try {
    const api = new BaobabApi('default', 'https://baobab.example');
    assert.equal(await api.finishSignIn(), null);
    await api.signInWithBaobab({ clientId: 'default.portal' });
    assert.equal(left.origin + left.pathname, 'https://baobab.example/oauth2/authorize');
    assert.equal(left.searchParams.get('redirect_uri'), 'https://portal.example/portal/');
    const challenge = left.searchParams.get('code_challenge');

    global.location.search = '?code=stolen&state=someone-elses';
    assert.equal(await api.finishSignIn(), null);
    global.location.search = '?code=c1&state=' + left.searchParams.get('state');
    global.fetch = async (url, options) => {
      if (url.endsWith('/oauth2/token')) {
        const verifier = options.body.get('code_verifier');
        assert.equal(require('node:crypto').createHash('sha256').update(verifier).digest('base64url'), challenge);
        assert.equal(options.credentials, 'omit');
        return new Response(JSON.stringify({ access_token: 'access', expires_in: 3600 }));
      }
      assert.equal(options.headers.get('Authorization'), 'Bearer access');
      return new Response(JSON.stringify({ username: 'anna', tenantId: 'default' }));
    };
    assert.equal((await api.finishSignIn()).username, 'anna');
    assert.equal(store.size, 0);
    let revoked;
    global.fetch = async (url, options) => { revoked = [url, options.body.get('token'), options.body.get('client_id')]; return new Response(null); };
    await api.logout();
    assert.deepEqual(revoked, ['https://baobab.example/oauth2/revoke', 'access', 'default.portal']);
    assert.equal(api.user, null);
  } finally { delete global.sessionStorage; delete global.history; delete global.location; }
});

test('two sign-ins started in two tabs finish on their own, and one without the API reads /userinfo', async () => {
  const store = new Map();
  const lefts = [];
  global.sessionStorage = { getItem: key => store.get(key) ?? null, setItem: (key, value) => store.set(key, value), removeItem: key => store.delete(key) };
  global.history = { state: null, replaceState: () => { global.location.search = ''; } };
  global.location = { origin: 'https://portal.example', pathname: '/portal/', search: '', hash: '', assign: url => { lefts.push(new URL(url)); } };
  try {
    const api = new BaobabApi('default', 'https://baobab.example');
    await api.signInWithBaobab({ clientId: 'default.portal', scope: 'openid profile email api' });
    await api.signInWithBaobab({ clientId: 'default.portal', scope: 'openid profile email' });
    assert.equal(store.size, 2);
    global.location.search = '?code=c2&state=' + lefts[1].searchParams.get('state');
    global.fetch = async (url) => url.endsWith('/oauth2/token')
      ? new Response(JSON.stringify({ access_token: 'access', expires_in: 3600 }))
      : (assert.equal(url, 'https://baobab.example/userinfo'), new Response(JSON.stringify({ sub: 'u1', preferred_username: 'anna', tenant: 'default' })));
    assert.equal((await api.finishSignIn()).username, 'anna');
    assert.equal(store.size, 1);
  } finally { delete global.sessionStorage; delete global.history; delete global.location; }
});

test('a portal on Desk\'s address keeps Desk\'s session cookie across reloads, with the CSRF token on changes', async () => {
  global.document = { querySelector: () => null, cookie: 'theme=dark; XSRF-TOKEN=abc%3D1' };
  try {
    const user = { id: '1', username: 'clerk', tenantId: 'tenant-test', roles: [] };
    const seen = [];
    global.fetch = async (url, options) => {
      seen.push({ url, method: options.method ?? 'GET', credentials: options.credentials,
        tenant: options.headers.get('X-Baobab-Tenant'), csrf: options.headers.get('X-XSRF-TOKEN'), auth: options.headers.get('Authorization') });
      if (url === '/api/auth/me') return new Response(JSON.stringify(user));
      if (url === '/api/auth/login') return new Response(JSON.stringify({ expiresAt: new Date(Date.now() + 60000).toISOString(), user }));
      return new Response('{}');
    };
    // A reload: the browser still has the session, in whichever workspace it was opened.
    const reloaded = new BaobabApi('default', '', { session: 'cookie' });
    assert.deepEqual(await reloaded.resume(), user);
    assert.equal(reloaded.tenant, 'tenant-test');
    await reloaded.saveDocument('Task', 'T-1', { subject: 'x' });
    await reloaded.logout();
    assert.deepEqual(seen.map(({ url, method, credentials, tenant, csrf, auth }) => [url, method, credentials, tenant, csrf, auth]), [
      ['/api/auth/me', 'GET', 'same-origin', null, null, null],
      ['/api/document/Task/T-1', 'PUT', 'same-origin', 'tenant-test', 'abc=1', null],
      ['/api/auth/logout', 'POST', 'same-origin', 'tenant-test', 'abc=1', null],
    ]);
    // No token comes back to the script: the cookie is the session.
    const signedIn = new BaobabApi('tenant-test', '', { session: 'cookie' });
    assert.deepEqual(await signedIn.login('clerk', 'secret'), user);
    // Without a session, resume answers null; without the option it never asks.
    global.fetch = async () => new Response(JSON.stringify({ detail: 'unauthorized' }), { status: 401 });
    assert.equal(await new BaobabApi('default', '', { session: 'cookie' }).resume(), null);
    assert.equal(await new BaobabApi('default', '').resume(), null);
  } finally { delete global.document; }
});

test('workflow helpers call the workflow API as the signed-in user', async () => {
  const seen = [];
  global.fetch = async (url, options) => {
    seen.push([url, options.method ?? 'GET', options.body ?? null, options.headers.get('Idempotency-Key')]);
    return url.endsWith('/T-2') ? new Response(null, { status: 204 }) : new Response('{"state":"Review","moved":true}');
  };
  const api = new BaobabApi('default', '');
  assert.equal(await api.workflowStatus('Loan', 'T-2'), null);
  await api.workflowAct('Loan', 'L 1', 'Approve', { expectedStep: 's1', idempotencyKey: 'k1' });
  await api.workflowPending({ overdue: true, limit: 5 });
  await api.workflowPreview('Loan', { amount: 10 });
  await api.stage('Loan', 'L 1');
  assert.deepEqual(seen, [
    ['/api/workflow/Loan/T-2', 'GET', null, null],
    ['/api/workflow/Loan/L%201/actions', 'POST', '{"action":"Approve","reason":null,"expected_step":"s1","to":null,"group":null}', 'k1'],
    ['/api/workflow/pending?overdue=true&limit=5', 'GET', null, null],
    ['/api/workflow/Loan/preview', 'POST', '{"amount":10}', null],
    ['/api/workflow/Loan/L%201/stage', 'GET', null, null],
  ]);
});

test('a sign-in that needs a code says so, and the code is sent back as a factor', async () => {
  const api = new BaobabApi('default');
  const user = { id: '1', username: 'ann', tenantId: 'default', roles: [], metadata: {} };
  global.fetch = async (url, options) => {
    const body = JSON.parse(options.body);
    if (!body.factors) {
      return new Response(JSON.stringify({ reason: 'NEXT_STEP', challenge: 'otp', details: { label: 'Code' } }), { status: 401 });
    }
    assert.deepEqual(body.factors, { otp: '123456' });
    return new Response(JSON.stringify({ accessToken: 't', expiresAt: new Date(Date.now() + 60000).toISOString(), user }));
  };
  const refused = await api.login('ann', 'pw').catch(error => error);
  assert.ok(refused instanceof BaobabApiError);
  assert.deepEqual(refused.nextStep, { challenge: 'otp', details: { label: 'Code' } });
  assert.deepEqual(await api.login('ann', 'pw', { [refused.nextStep.challenge]: '123456' }), user);
});

test('forgotten passwords: ask for a link, then reset with its token', async () => {
  const api = new BaobabApi('default');
  const calls = [];
  global.fetch = async (url, options) => { calls.push([url, JSON.parse(options.body)]); return new Response(null, { status: url.endsWith('forgot') ? 202 : 204 }); };
  await api.forgotPassword('ann@example.org');
  await api.resetPassword('tok', 'New-password-1!');
  assert.deepEqual(calls, [['/api/auth/password/forgot', { email: 'ann@example.org' }], ['/api/auth/password/reset', { token: 'tok', password: 'New-password-1!' }]]);
});

test('late answers only affect the session they were sent in', async () => {
  const api = new BaobabApi('tenant-test');
  const signedIn = user => new Response(JSON.stringify({ accessToken: user.id, expiresAt: new Date(Date.now() + 60000).toISOString(), user }));
  const a = { id: 'a', username: 'a', tenantId: 'tenant-test' }, b = { id: 'b', username: 'b', tenantId: 'tenant-test' };
  let release;
  global.fetch = async url => url === '/api/auth/login' ? signedIn(a) : new Response('{}');
  await api.login('a', 'password');

  // A request from A's session answers 401 only after B signed in: B stays signed in.
  global.fetch = async url => url === '/api/auth/login' ? signedIn(b)
    : new Promise(resolve => { release = () => resolve(new Response(JSON.stringify({ detail: 'expired' }), { status: 401 })); });
  const old = api.request('/api/document/Task');
  await new Promise(resolve => setImmediate(resolve));
  global.fetch = async () => signedIn(b);
  await api.login('b', 'password');
  release();
  await assert.rejects(old, error => error.status === 401);
  assert.equal(api.user.id, 'b');

  // A sign-in that answers after a sign-out must not sign the person back in, and its session is ended with its own token.
  const ended = [];
  global.fetch = (url, init) => url === '/api/auth/logout'
    ? (ended.push(init.headers.get('Authorization')), Promise.resolve(new Response(null, { status: 204 })))
    : new Promise(resolve => { release = () => resolve(signedIn({ ...a, id: 'late-token' })); });
  const late = api.login('a', 'password');
  await new Promise(resolve => setImmediate(resolve));
  api.clearSession();
  release();
  await assert.rejects(late);
  assert.equal(api.user, null);
  assert.deepEqual(ended, ['Bearer late-token']);

  // Replaced by a newer sign-in: the late one ends only its own token, and the newer one stays.
  ended.length = 0;
  global.fetch = (url, init) => url === '/api/auth/logout'
    ? (ended.push(init.headers.get('Authorization')), Promise.resolve(new Response(null, { status: 204 })))
    : new Promise(resolve => { release = () => resolve(signedIn({ ...a, id: 'older-token' })); });
  const older = api.login('a', 'password');
  await new Promise(resolve => setImmediate(resolve));
  const releaseOlder = release;
  global.fetch = (url, init) => url === '/api/auth/logout'
    ? (ended.push(init.headers.get('Authorization')), Promise.resolve(new Response(null, { status: 204 })))
    : Promise.resolve(signedIn(b));
  await api.login('b', 'password');
  releaseOlder();
  await assert.rejects(older);
  assert.equal(api.user.id, 'b');
  assert.deepEqual(ended, ['Bearer older-token']);

  // Ending it may fail: the person stays signed out, and the error is the replaced sign-in, not the network.
  api.clearSession();
  global.fetch = url => url === '/api/auth/logout' ? Promise.reject(new Error('offline'))
    : new Promise(resolve => { release = () => resolve(signedIn(a)); });
  const offline = api.login('a', 'password');
  await new Promise(resolve => setImmediate(resolve));
  api.clearSession();
  release();
  await assert.rejects(offline, /replaced/);
  assert.equal(api.user, null);
});

test('a change that needs confirming says so, and confirmIdentity opens the page and comes back here', () => {
  assert.equal(new BaobabApiError(403, { code: 'BB-17' }).needsConfirmation, true);
  assert.equal(new BaobabApiError(403, { code: 'BB-20' }).needsConfirmation, false);
  let opened = null;
  global.location = { pathname: '/portal/', search: '?tab=2', hash: '#/apps', assign: url => { opened = url; } };
  try {
    new BaobabApi('default', '/baobab').confirmIdentity();
    assert.equal(opened, '/baobab/desk-ui/confirm?back=' + encodeURIComponent('/portal/?tab=2#/apps'));
    new BaobabApi('default', '').confirmIdentity({ returnTo: '//elsewhere.example/' });
    assert.equal(opened, '/desk-ui/confirm?back=' + encodeURIComponent('/portal/'));
  } finally { delete global.location; }
});

test('a create sends its idempotency key so a retry makes one record', async () => {
  const seen = [];
  global.fetch = async (url, options) => {
    seen.push([url, options.method, new Headers(options.headers).get('Idempotency-Key')]);
    return new Response(JSON.stringify({ name: 'T-1' }), { status: 201 });
  };
  const api = new BaobabApi('default', '');
  await api.createDocument('Task', { subject: 'x' }, { idempotencyKey: 'k-1' });
  await api.createDocument('Task', { subject: 'x' });
  assert.deepEqual(seen, [['/api/document/Task', 'POST', 'k-1'], ['/api/document/Task', 'POST', null]]);
});

test('progress is read by its key', async () => {
  const seen = [];
  global.fetch = async (url) => {
    seen.push(url);
    return new Response(JSON.stringify({ key: 'import:42', state: 'RUNNING', percent: 40 }), { status: 200 });
  };
  const api = new BaobabApi('default', '');
  const progress = await api.getProgress('import:42');
  assert.equal(progress.percent, 40);
  assert.deepEqual(seen, ['/api/progress/import%3A42']);
});
