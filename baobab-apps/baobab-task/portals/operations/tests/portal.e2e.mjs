import { chromium } from 'playwright';
import assert from 'node:assert/strict';
import { writeFile } from 'node:fs/promises';
import { join } from 'node:path';

// CLI-owned synthetic server only: never accept an ordinary user database or an arbitrary origin.
const { BAOBAB_PORTAL_TEST_HOST: host, BAOBAB_PORTAL_TEST_RUN_ID: runId,
  BAOBAB_PORTAL_TEST_RESULTS: root, BAOBAB_PORTAL_PREFIX: prefix, CHROME_BIN: executablePath } = process.env;
assert(host && root && runId && prefix && executablePath, 'Run this test through baobab portal e2e task operations');
assert.equal(new URL(host).hostname, '127.0.0.1');
const identityResponse = await fetch(host + '/api/testing/identity', {
  headers: { Authorization: 'Basic ' + Buffer.from('developer-client:developer-secret').toString('base64') },
});
assert.equal(identityResponse.status, 200);
assert.equal((await identityResponse.json()).runId, runId, 'Refuse tests against an unowned server');
assert.equal((await fetch(host + '/api/task/portal/overview')).status, 401, 'Public portal assets must not expose business APIs');
const login = await fetch(host + '/api/auth/login', { method: 'POST', headers: {'Content-Type':'application/json','X-Baobab-Tenant':'default'},
  body: JSON.stringify({username:'developer@baobab.local',password:'developer-secret'}) });
assert.equal(login.status, 200);
const auth = await login.json();
assert.equal(auth.user.tenantId, 'default');
assert(auth.user.metadata && typeof auth.user.metadata === 'object');
// Exercise actual generated URLs, not only mocked servlet-context formatting.
for (const privateFile of [true, false]) {
  const form = new FormData();
  form.set('file', new Blob(['prefix media check'], {type:'text/plain'}), 'prefix.txt');
  form.set('documentType', 'Task'); form.set('attachmentDraftId', 'prefix-media-check');
  form.set('isPrivate', String(privateFile));
  const uploaded = await fetch(host + '/api/core/files/upload', {method:'POST', body:form,
    headers:{Authorization:'Bearer '+auth.accessToken, 'X-Baobab-Tenant':'default'}});
  assert.equal(uploaded.status, 201, await uploaded.clone().text());
  const file = await uploaded.json();
  const mount = new URL(host).pathname.replace(/\/$/, '');
  assert(file.url.startsWith(mount + (privateFile ? '/api/core/files/' : '/files/public/')));
  assert(file.downloadUrl.startsWith(mount + '/api/core/files/'));
  const content = await fetch(new URL(file.url, host), {headers: privateFile ?
    {Authorization:'Bearer '+auth.accessToken, 'X-Baobab-Tenant':'default'} : {}});
  assert.equal(content.status, 200);
  assert.equal(await content.text(), 'prefix media check');
  if (privateFile) assert.equal((await fetch(new URL(file.url, host))).status, 401);
}
const api = async (path) => {
  const response = await fetch(host + path, {headers:{Authorization:'Bearer '+auth.accessToken,'X-Baobab-Tenant':'default'}});
  assert.equal(response.status, 200, path);
  return response.json();
};
// The server starts empty apart from the app's sample records, so the workflow brings its own.
const insert = async (type, values) => {
  const response = await fetch(host + '/api/document/' + type, {method:'POST', body:JSON.stringify(values),
    headers:{Authorization:'Bearer '+auth.accessToken,'X-Baobab-Tenant':'default','Content-Type':'application/json'}});
  assert.equal(response.status, 201, await response.clone().text());
  return response.json();
};
const day = offset => new Date(Date.now() + offset * 86400000).toISOString().slice(0, 10);
const project = await insert('Project', {project_name:'Portal check', status:'Planning', start_date:day(-7), end_date:day(21)});
await insert('Task', {subject:'Review the portal evidence', status:'Open', priority:'High', project:project.id, due_date:day(-2),
  sub_task_items:[{title:'Confirm the evidence is complete',status:'Todo'},{title:'Record the decision',status:'Todo'}]});
for (const [index, status] of ['Open','In Progress','Blocked','Done','Open','Open','Blocked','In Progress','Open'].entries()) {
  await insert('Task', {subject:'Portal check task ' + (index + 1), status, priority:'Medium', project:project.id, due_date:day(index + 1)});
}
const before = await api('/api/task/portal/overview');
assert(before.total >= 10, 'The workflow records must be present');
const durations = [], checks = [], errors = [];
const browser = await chromium.launch({ executablePath, headless: true });
try {
  const page = await browser.newPage({viewport:{width:1360,height:980}});
  page.on('pageerror', error => errors.push(error.message));
  page.on('requestfinished', request => {
    if (request.url().startsWith(host + '/api/')) {
      const elapsed = request.timing().responseEnd;
      durations.push({method:request.method(),endpoint:new URL(request.url()).pathname,elapsed_ms:Math.round(elapsed)});
    }
  });
  await page.goto(host + prefix + '/', {waitUntil:'networkidle'});
  await page.getByRole('heading',{name:'Welcome to your workspace'}).waitFor();
  await page.getByLabel('Password',{exact:true}).fill('developer-secret');
  await page.getByRole('button',{name:'Enter workspace'}).click();
  await page.getByRole('heading',{name:'Delivery overview'}).waitFor();
  await page.waitForFunction(n => Number(document.querySelector('.metrics article strong')?.textContent) === n, before.active);
  assert.equal(await page.locator('.metrics').evaluate(el => getComputedStyle(el).gridTemplateColumns.split(' ').length), 4,
    'Compiled Tailwind responsive grid must have four desktop columns');
  checks.push('Login and all-tenant overview totals');
  await page.getByRole('button',{name:/Tasks/}).click();
  await page.getByRole('textbox',{name:'Search task title or reference'}).fill('Review the portal evidence');
  await page.waitForFunction(() => document.querySelectorAll('.task-title').length === 1);
  await page.getByRole('button',{name:'Review the portal evidence',exact:true}).click();
  const detail = page.getByRole('dialog',{name:'Review the portal evidence'});
  await detail.waitFor();
  assert.equal(await detail.locator('.checklist > div').count(), 2);
  const reference = (await detail.locator('.dialog-header .eyebrow').textContent()).split('/')[1].trim();
  await detail.getByLabel('Status',{exact:true}).selectOption('Done');
  const writeResponse = page.waitForResponse(response => response.request().method()==='PUT' && response.url().includes('/api/document/Task/'));
  await detail.getByRole('button',{name:'Save changes',exact:true}).click();
  const savedResponse = await writeResponse;
  assert.equal(savedResponse.status(), 200, await savedResponse.text());
  const updated = await api('/api/document/Task/'+encodeURIComponent(reference));
  assert.equal(updated.status, 'Done');
  assert.equal(updated.sub_task_items.length, 2, 'A status update must preserve existing related checklist records');
  checks.push('Server-side search, related checklist and persisted lifecycle update');
  await detail.getByRole('button',{name:'Close',exact:true}).click();
  await page.getByRole('button',{name:/New task/}).click();
  const create = page.getByRole('dialog',{name:'Give the next step a home.'});
  await create.getByLabel('Task title',{exact:true}).fill('Portal E2E handover');
  await create.getByLabel('Project',{exact:true}).selectOption({label:'Portal check'});
  await create.getByLabel('Priority',{exact:true}).selectOption('High');
  await create.getByLabel('Context',{exact:true}).fill('Synthetic isolated test: created through the portal and verified through the document API.');
  await create.getByRole('button',{name:'Create task',exact:true}).click();
  const created = page.getByRole('dialog',{name:'Portal E2E handover'});
  await created.waitFor();
  const createdRef = (await created.locator('.dialog-header .eyebrow').textContent()).split('/')[1].trim();
  const stored = await api('/api/document/Task/'+encodeURIComponent(createdRef));
  assert.equal(stored.subject,'Portal E2E handover'); assert.equal(stored.priority,'High');
  assert(stored.project && stored.created_at && stored.created_by, 'Lifecycle must populate relationship and attribution');
  await created.getByRole('button',{name:'Close',exact:true}).click();
  checks.push('Create with project relationship and lifecycle attribution');
  await page.getByRole('button',{name:/Overview/,exact:false}).first().click();
  const after = await api('/api/task/portal/overview');
  assert.equal(after.total,before.total+1); assert.equal(after.done,before.done+1); assert.equal(after.overdue,before.overdue-1);
  await page.waitForFunction(n => Number(document.querySelector('.metrics article strong')?.textContent) === n, after.active);
  await page.screenshot({path:join(root,'portal-desktop.png'),fullPage:true});
  const readMs = await page.locator('.workspace-footer').textContent();
  await page.getByRole('button',{name:/Tasks/}).click();
  await page.waitForFunction(n => document.querySelectorAll('.task-title').length === Math.min(8,n), after.total);
  await page.screenshot({path:join(root,'portal-queue.png'),fullPage:true});
  await page.getByRole('button',{name:'Sign out of workspace',exact:true}).click();
  await page.getByRole('heading',{name:'Welcome to your workspace'}).waitFor();
  assert.equal(await page.locator('.metrics').count(),0);
  assert(!(await page.locator('body').textContent()).includes('Portal E2E handover'));
  await page.setViewportSize({width:390,height:844});
  await page.screenshot({path:join(root,'portal-mobile-login.png'),fullPage:true});
  await page.getByLabel('Password',{exact:true}).fill('developer-secret');
  await page.getByRole('button',{name:'Enter workspace'}).click();
  await page.getByRole('heading',{name:'Delivery overview'}).waitFor();
  await page.waitForFunction(n => Number(document.querySelector('.metrics article strong')?.textContent) === n, after.active);
  assert(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth), 'Mobile page must not overflow horizontally');
  assert.equal(await page.locator('.metrics').evaluate(el => getComputedStyle(el).gridTemplateColumns.split(' ').length), 2,
    'Compiled Tailwind responsive grid must have two mobile columns');
  assert(await page.getByRole('button',{name:'Sign out of workspace',exact:true}).isVisible());
  await page.screenshot({path:join(root,'portal-mobile.png'),fullPage:true});
  checks.push('Logout clears record data; mobile login and overview with usable sign-out');
  if (process.env.BAOBAB_PORTAL_TEST_DESK === 'true') {
    await page.setViewportSize({width:1360,height:980});
    assert.equal(await page.getByRole('link', {name:'Open Desk ↗',exact:true}).getAttribute('href'), new URL(host).pathname.replace(/\/$/, '') + '/desk-ui/desk');
    await page.goto(host+'/desk-ui/desk/app/Task/'+encodeURIComponent(createdRef),{waitUntil:'networkidle'});
    await page.waitForURL('**/desk-ui/login**');
    await page.getByLabel('Username or email',{exact:true}).fill('developer@baobab.local');
    await page.locator('input[type="password"]').fill('developer-secret');
    await page.getByRole('button',{name:/Sign in/i}).click();
    await page.waitForURL('**/desk-ui/desk/app/Task/**');
    await page.waitForFunction(subject => Array.from(document.querySelectorAll('input,textarea'))
      .some(field => field.value === subject) || document.body.innerText.includes(subject), 'Portal E2E handover');
    await page.screenshot({path:join(root,'desk-deployed-task.png'),fullPage:true});
    const missing = await fetch(host+'/desk-ui/missing-bundle.js');
    assert.equal(missing.status,404,'Missing Desk assets must not return successful HTML');
    checks.push('Compiled same-host Desk: deep-link login, portal-created Task visible, missing assets return 404');
  }
  assert.deepEqual(errors,[], 'Browser must not report JavaScript errors');
  await writeFile(join(root,'browser-results.json'),JSON.stringify({status:'passed',run_id:runId,checks,before,after,durations,footer:readMs,
    note:'One synthetic functional session, not a load/capacity benchmark. Read and write payloads differ.'},null,2));
  console.log(checks.map(c=>'PASS '+c).join('\n'));
} catch (error) {
  const pages=browser.contexts().flatMap(c=>c.pages());
  if(pages[0]) await pages[0].screenshot({path:join(root,'portal-failure.png'),fullPage:true}).catch(()=>{});
  if(pages[0]) await writeFile(join(root,'portal-accessibility.txt'),await pages[0].locator('body').ariaSnapshot()).catch(()=>{});
  throw error;
} finally {
  await browser.close();
  await fetch(host+'/api/auth/logout',{method:'POST',headers:{Authorization:'Bearer '+auth.accessToken,'X-Baobab-Tenant':'default'}}).catch(()=>{});
}
