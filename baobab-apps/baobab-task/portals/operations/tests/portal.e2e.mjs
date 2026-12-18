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
const project = await insert('Project', {project_name:'Customer self-service', status:'Planning', start_date:day(-7), end_date:day(21)});
await insert('Task', {subject:'Review the first applications', status:'Open', priority:'High', project:project.id, due_date:day(-2),
  sub_task_items:[{title:'Confirm the evidence is complete',status:'Todo'},{title:'Record the decision',status:'Todo'}]});
const work = [['Design the document upload', 'Open'], ['Agree the consent wording', 'In Progress'], ['Get the test accounts', 'Blocked'],
  ['Write the welcome email', 'Done'], ['Plan the pilot week', 'Open'], ['Check the form on a slow phone', 'Open'],
  ['Connect the identity check', 'Blocked'], ['Train the support team', 'In Progress'], ['Set the launch date', 'Open']];
for (const [index, [subject, status]] of work.entries()) {
  await insert('Task', {subject, status, priority:index % 3 ? 'Medium' : 'High', project:project.id, due_date:day(index + 1)});
}
const before = await api('/api/task/portal/overview');
assert(before.total >= 10, 'The workflow records must be present');
const send = async (method, path, values) => fetch(host + path, {method, body:JSON.stringify(values),
  headers:{Authorization:'Bearer '+auth.accessToken,'X-Baobab-Tenant':'default','Content-Type':'application/json'}});
const checks = [];

// The app's own rules, through the API every client uses.
const me = (await api('/api/document/User/' + encodeURIComponent('developer@baobab.local'))).id;
const assigned = await insert('Task', {subject:'Assigned through the API', status:'Open', priority:'Low', assigned_to:me});
let inbox;
for (let attempt = 0; attempt < 40; attempt++) {
  inbox = await api('/api/notifications/inbox');
  if (inbox.items.some(item => item.title === 'New task: Assigned through the API')) break;
  await new Promise(resolve => setTimeout(resolve, 250));
}
const told = inbox.items.find(item => item.title === 'New task: Assigned through the API');
assert(told, 'The assignee must be notified');
assert.equal(told.link, '/desk/app/Task/' + assigned.name);
const complete = '/api/document/Task/' + encodeURIComponent(assigned.name) + '/method/complete';
assert.equal((await send('POST', complete, {})).status, 200);
const again = await send('POST', complete, {});
assert.equal(again.status, 409);
assert.equal((await again.json()).code, 'TASK-11');
const activated = await send('POST', '/api/document/Project/' + encodeURIComponent(project.name) + '/method/activate', {comment:'Go ahead'});
assert.equal(activated.status, 200, await activated.clone().text());
const active = await api('/api/document/Project/' + encodeURIComponent(project.name));
assert.equal(active.status, 'Active');
assert(active.task, 'Activating a project gives it a first task');
const reminder = await api('/api/document/ScheduledJob/' + encodeURIComponent('taskReminders.remindAboutOverdueTasks'));
assert.equal(reminder.schedule, '0 0 7 * * *');
assert.equal((await fetch(host + '/api/task/portal/tasks?limit=1000', {headers:{Authorization:'Bearer '+auth.accessToken,'X-Baobab-Tenant':'default'}})).status, 400);
checks.push('Assignment notification, complete and activate actions, scheduled reminder');
const start = await api('/api/task/portal/overview');

const durations = [], errors = [];
const browser = await chromium.launch({ executablePath, headless: true });
try {
  const page = await browser.newPage({viewport:{width:1360,height:980}});
  page.on('pageerror', error => errors.push(error.message));
  page.on('requestfinished', request => {
    if (request.url().startsWith(host + '/api/')) {
      durations.push({method:request.method(),endpoint:new URL(request.url()).pathname,elapsed_ms:Math.round(request.timing().responseEnd)});
    }
  });
  const signIn = async () => {
    await page.getByLabel('Email or username',{exact:true}).fill('developer@baobab.local');
    await page.getByLabel('Password',{exact:true}).fill('developer-secret');
    await page.getByRole('button',{name:'Sign in',exact:true}).click();
  };
  const account = async choice => {
    await page.getByRole('button',{name:'Your account'}).click();
    await page.getByRole('menuitem',{name:choice}).click();
  };
  const unfinished = n => page.waitForFunction(value =>
    document.querySelector('[aria-label=Totals] article p')?.textContent === String(value), n);
  const columns = () => page.locator('[aria-label=Totals]').evaluate(el => getComputedStyle(el).gridTemplateColumns.split(' ').length);

  await page.goto(host + prefix + '/tasks', {waitUntil:'networkidle'});
  await page.getByRole('heading',{name:'Sign in'}).waitFor();
  await signIn();
  await page.getByRole('heading',{name:'Tasks',exact:true}).waitFor();
  assert(page.url().endsWith(prefix + '/tasks'), 'Signing in must lead to the page that was asked for');
  await page.getByRole('link',{name:'Overview',exact:true}).click();
  await unfinished(start.active);
  assert.equal(await columns(), 4, 'Four columns on a desktop');
  checks.push('Sign-in returns to the page asked for; overview totals');

  await page.getByRole('link',{name:'Tasks',exact:true}).click();
  await page.locator('tbody tr').first().waitFor();
  await page.getByRole('searchbox',{name:'Search tasks'}).fill('Review the first applications');
  await page.waitForFunction(() => document.querySelectorAll('tbody tr').length === 1);
  await page.getByRole('link',{name:'Review the first applications',exact:true}).click();
  const detail = page.getByRole('dialog',{name:'Review the first applications'});
  await detail.waitFor();
  assert.equal(await detail.locator('li').count(), 2);
  const reference = new URL(page.url()).searchParams.get('task');
  for (const status of ['In Progress', 'Done']) { // Twice: the second save must use the version the first one gave.
    await detail.getByLabel('Status',{exact:true}).selectOption(status);
    const saving = page.waitForResponse(response => response.request().method()==='PUT' && response.url().includes('/api/document/Task/'));
    await detail.getByRole('button',{name:'Save',exact:true}).click();
    const saved = await saving;
    assert.equal(saved.status(), 200, await saved.text());
    await detail.getByRole('button',{name:'Save',exact:true}).waitFor();
  }
  const updated = await api('/api/document/Task/'+encodeURIComponent(reference));
  assert.equal(updated.status, 'Done');
  assert.equal(updated.sub_task_items.length, 2, 'A status update must preserve the checklist');
  await page.screenshot({path:join(root,'portal-task.png')});
  assert.equal((await send('PUT', '/api/document/Task/'+encodeURIComponent(reference), {priority:'Low'})).status, 200);
  await detail.getByLabel('Priority',{exact:true}).selectOption('Medium');
  await detail.getByRole('button',{name:'Save',exact:true}).click();
  await detail.getByRole('alert').waitFor();
  assert.equal((await api('/api/document/Task/'+encodeURIComponent(reference))).priority, 'Low', 'An edit must not overwrite a newer one');
  await detail.getByRole('button',{name:'Close',exact:true}).click();
  await detail.waitFor({state:'detached'});
  checks.push('Search, saving twice, and refusing to overwrite a newer change');

  await page.getByRole('link',{name:'New task'}).click();
  const create = page.getByRole('dialog',{name:'New task'});
  await create.getByLabel('Subject',{exact:true}).fill('Prepare the handover');
  await create.getByLabel('Project',{exact:true}).selectOption({label:'Customer self-service'});
  await create.getByLabel('Priority',{exact:true}).selectOption('High');
  await create.getByLabel('Description',{exact:true}).fill('Created through the portal and verified through the document API.');
  await create.getByRole('button',{name:'Create',exact:true}).click();
  const created = page.getByRole('dialog',{name:'Prepare the handover'});
  await created.waitFor();
  const createdRef = new URL(page.url()).searchParams.get('task');
  const stored = await api('/api/document/Task/'+encodeURIComponent(createdRef));
  assert.equal(stored.subject,'Prepare the handover'); assert.equal(stored.priority,'High');
  assert(stored.project && stored.created_at && stored.created_by, 'Lifecycle must populate relationship and attribution');
  await created.getByRole('button',{name:'Close',exact:true}).click();
  await created.waitFor({state:'detached'});
  checks.push('Create with project relationship and lifecycle attribution');

  await page.getByRole('link',{name:'Overview',exact:true}).click();
  const after = await api('/api/task/portal/overview');
  assert.equal(after.total,start.total+1); assert.equal(after.done,start.done+1); assert.equal(after.overdue,start.overdue-1);
  await unfinished(after.active);
  await page.waitForTimeout(5500); // The messages go away by themselves.
  await page.screenshot({path:join(root,'portal-desktop.png'),fullPage:true});
  await page.getByRole('link',{name:'Tasks',exact:true}).click();
  await page.waitForFunction(n => document.querySelectorAll('tbody tr').length === Math.min(8,n), after.total);
  await page.screenshot({path:join(root,'portal-queue.png'),fullPage:true});
  await page.getByRole('link',{name:'Projects',exact:true}).click();
  await page.getByRole('link',{name:/^Customer self-service (Active|Planning)/}).click();
  await page.waitForFunction(() => document.querySelector('[aria-label=Project]')?.selectedOptions[0]?.textContent.trim() === 'Customer self-service');
  await page.screenshot({path:join(root,'portal-project.png'),fullPage:true});
  checks.push('A project opens its own tasks');

  await account('Sign out');
  await page.getByRole('heading',{name:'Sign in'}).waitFor();
  assert(!(await page.locator('body').textContent()).includes('Prepare the handover'));
  await page.setViewportSize({width:390,height:844});
  await page.screenshot({path:join(root,'portal-mobile-login.png'),fullPage:true});
  await signIn();
  await unfinished(after.active);
  assert(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth), 'Mobile page must not overflow horizontally');
  assert.equal(await columns(), 2, 'Two columns on a phone');
  assert(await page.getByRole('button',{name:'Your account'}).isVisible());
  await page.screenshot({path:join(root,'portal-mobile.png'),fullPage:true});
  checks.push('Signing out clears record data; sign-in and overview on a phone');
  if (process.env.BAOBAB_PORTAL_TEST_DESK === 'true') {
    await page.setViewportSize({width:1360,height:980});
    await page.goto(host+'/desk-ui/desk/app/Task/'+encodeURIComponent(createdRef),{waitUntil:'networkidle'});
    await page.waitForURL('**/desk-ui/login**');
    await page.getByLabel('Username or email',{exact:true}).fill('developer@baobab.local');
    await page.locator('input[type="password"]').fill('developer-secret');
    await page.getByRole('button',{name:/Sign in/i}).click();
    await page.waitForURL('**/desk-ui/desk/app/Task/**');
    await page.waitForFunction(subject => Array.from(document.querySelectorAll('input,textarea'))
      .some(field => field.value === subject) || document.body.innerText.includes(subject), 'Prepare the handover');
    await page.screenshot({path:join(root,'desk-deployed-task.png'),fullPage:true});
    const missing = await fetch(host+'/desk-ui/missing-bundle.js');
    assert.equal(missing.status,404,'Missing Desk assets must not return successful HTML');
    checks.push('Compiled same-host Desk: deep-link login, portal-created Task visible, missing assets return 404');
  }
  assert.deepEqual(errors,[], 'Browser must not report JavaScript errors');
  await writeFile(join(root,'browser-results.json'),JSON.stringify({status:'passed',run_id:runId,checks,before,after,durations,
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
