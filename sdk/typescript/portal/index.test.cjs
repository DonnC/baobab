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

test('Task summary page escapes record text, counts by status and marks late tasks', async () => {
  const fs = require('node:fs');
  const definition = JSON.parse(fs.readFileSync(require('node:path').join(__dirname,
    '../../../baobab-apps/baobab-task/src/main/resources/baobab/web-pages/task-operations-overview.webpage.json'), 'utf8'));
  const nodes = new Map();
  const listeners = [];
  const root = { addEventListener: (type, handler) => listeners.push(handler), removeEventListener() {} };
  const page = { root, onCleanup() {}, query: selector => {
    if (!nodes.has(selector)) nodes.set(selector, { innerHTML: '' });
    return nodes.get(selector);
  } };
  const tasks = [{ name: 'old', status: 'Open', due_date: '2000-01-01', subject: '<img src=x onerror=alert(1)>' },
                 { name: 'future', status: 'Blocked', due_date: '2030-01-01', subject: 'Later' },
                 { name: 'done', status: 'Done', due_date: '1999-01-01', subject: 'Finished' }];
  const visited = [];
  const api = { today: () => '2026-10-04', list: async document => document === 'Task' ? tasks : [], navigate: url => visited.push(url) };
  await new Function('baobab', 'page', `return (async () => { ${definition.script} })();`)(api, page);
  const counts = nodes.get('[data-counts]').innerHTML;
  assert.match(counts, /<strong>1<\/strong>\s*<span>Open<\/span>/);
  assert.match(counts, /<strong>1<\/strong>\s*<span>Done<\/span>/);
  const due = nodes.get('[data-due]').innerHTML;
  assert.ok(due.includes('&lt;img'));
  assert.ok(!due.includes('<img'));
  assert.ok(!due.includes('Finished'), 'done tasks are not waiting');
  assert.equal((due.match(/ts-late/g) || []).length, 1);
  listeners[0]({ target: { closest: () => ({ dataset: { task: 'old' } }) } });
  assert.deepEqual(visited, ['/desk/app/Task/old']);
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
  global.fetch = async () => new Response(JSON.stringify({ message: 'unauthorized' }), { status: 401 });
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

test('portals find, start and follow bots with the signed-in session and the automation protocol', async () => {
  const api = new BaobabApi('default', '');
  const calls = [];
  global.fetch = async (url, options) => {
    calls.push({ url, method: options.method ?? 'GET', protocol: options.headers.get('X-Baobab-Automation-Protocol'),
      tenant: options.headers.get('X-Baobab-Tenant'), body: options.body });
    return new Response('[]');
  };
  await api.bots({ search: 'invoice', document: 'Invoice' });
  await api.startBot('invoice-bot', 'k1', { reference: { documentType: 'Invoice', name: 'INV-001' } });
  await api.runs({ reference: { documentType: 'Invoice', name: 'INV-001' }, state: 'PAUSED' });
  await api.controlRun('run 1', 'pause');
  assert.deepEqual(calls.map(c => `${c.method} ${c.url}`), [
    'GET /api/automation/bots?search=invoice&document=Invoice',
    'POST /api/automation/runs',
    'GET /api/automation/runs?referenceType=Invoice&reference=INV-001&state=PAUSED',
    'POST /api/automation/runs/run%201/control/PAUSE']);
  assert.ok(calls.every(c => c.protocol === 'experimental-1' && c.tenant === 'default'));
  assert.deepEqual(JSON.parse(calls[1].body), { workflow: 'invoice-bot', instanceKey: 'k1', input: {},
    referenceType: 'Invoice', reference: 'INV-001' });
  assert.throws(() => api.controlRun('run-1', 'delete'), /pause, resume or stop/);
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
  assert.deepEqual(calls, [
    ['/api/notifications/inbox?unread=true&limit=10', 'GET', undefined],
    ['/api/notifications/inbox/n2/read', 'POST', '{}'],
    ['/api/notifications/inbox/n1/dismiss', 'POST', '{}'],
    ['/api/notifications/preferences', 'PUT', '{"muted":[{"event":"","channel_type":"email"}]}'],
  ]);
});
