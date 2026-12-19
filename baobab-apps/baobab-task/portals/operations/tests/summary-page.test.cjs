const { test } = require('node:test');
const assert = require('node:assert/strict');

test('Task summary page escapes record text, counts by status and marks late tasks', async () => {
  const fs = require('node:fs');
  const definition = JSON.parse(fs.readFileSync(require('node:path').join(__dirname,
    '../../../src/main/resources/baobab/web-pages/task-operations-overview.webpage.json'), 'utf8'));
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
