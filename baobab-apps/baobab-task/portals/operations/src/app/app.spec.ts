import { TestBed } from '@angular/core/testing';
import { provideRouter, withComponentInputBinding } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { BaobabApi, BaobabApiError } from '@baobab/portal-sdk';

import { routes } from './app.routes';
import { Due, isLate } from './core/due';
import { Session } from './core/session';

const person = { id: '1', username: 'ann', displayName: 'Ann Moyo', tenantId: 'default', roles: [], metadata: {} };
const review = { name: 'TSK-1', subject: 'Review', status: 'Open', priority: 'High', description: 'Old', version: 3 };
const row = { id: '1', name: 'TSK-1', subject: '<img src=x onerror=alert(1)>', status: 'Open', priority: 'High',
  dueDate: '2000-01-01', projectId: null, projectName: null, modifiedAt: null };

describe('Task operations', () => {
  let write: boolean;
  let answers: Record<string, unknown>;
  let requests: { path: string; options?: RequestInit }[];

  beforeEach(() => {
    // The simulated page has no dialogs.
    HTMLDialogElement.prototype.showModal ??= function (this: HTMLDialogElement) { this.open = true; };
    write = true;
    requests = [];
    answers = {
      '/api/task/portal/sign-in': {},
      '/api/task/portal/overview': { total: 100, active: 75, done: 25, blocked: 2, overdue: null, projects: 6 },
      '/api/task/portal/tasks': { items: [row], total: 41 },
      '/api/document/Project': [{ id: 'p1', name: 'Office', project_name: 'Office refit', status: 'Active' }],
      '/api/document/Task/TSK-1': review,
    };
    vi.spyOn(BaobabApi.prototype, 'login').mockResolvedValue(person);
    vi.spyOn(BaobabApi.prototype, 'logout').mockResolvedValue();
    vi.spyOn(BaobabApi.prototype, 'request').mockImplementation(async (path, options) => {
      requests.push({ path, options });
      const answer = path === '/api/system/status'
        ? { security: { documents: { Task: { read: true, write, create: write } } } } : answers[path.split('?')[0]];
      if (answer instanceof Error) throw answer;
      return answer as never;
    });
    TestBed.configureTestingModule({ providers: [provideRouter(routes, withComponentInputBinding())] });
  });
  afterEach(() => vi.restoreAllMocks());

  async function open(url: string, signedIn = true): Promise<HTMLElement> {
    if (signedIn) await TestBed.inject(Session).signIn('ann', 'secret', 'default');
    const harness = await RouterTestingHarness.create();
    await harness.navigateByUrl(url);
    await harness.fixture.whenStable();
    return harness.fixture.nativeElement;
  }

  const button = (page: HTMLElement, text: string) =>
    [...page.querySelectorAll('button')].find(each => each.textContent!.includes(text));

  it('asks for a sign-in before anything else, and offers Baobab’s own page only when it is set up', async () => {
    const page = await open('/tasks', false);
    expect(page.querySelector('h1')!.textContent).toBe('Sign in');
    expect(button(page, 'Sign in with Baobab')).toBeUndefined();
    expect(requests.map(request => request.path)).toEqual(['/api/task/portal/sign-in']);
  });

  it('offers Baobab’s own page again after a sign-in there failed, and says why', async () => {
    answers['/api/task/portal/sign-in'] = { client_id: 'default.app' };
    vi.spyOn(BaobabApi.prototype, 'finishSignIn').mockRejectedValue(new Error('Tick it under May See'));
    const leave = vi.spyOn(BaobabApi.prototype, 'signInWithBaobab').mockResolvedValue();
    await TestBed.inject(Session).finishSignIn();
    const page = await open('/', false);
    expect(page.querySelector('[role=alert]')!.textContent).toContain('May See');
    button(page, 'Sign in with Baobab')!.click();
    expect(leave).toHaveBeenCalledWith({ clientId: 'default.app', redirectUri: document.baseURI });
  });

  it('shows the server’s totals, and a dash for one the person may not see', async () => {
    const page = await open('/');
    expect([...page.querySelectorAll('[aria-label=Totals] article p:first-of-type')].map(each => each.textContent)).toEqual(['75', '–', '2', '25']);
  });

  it('shows record text as text, and counts all the matches', async () => {
    const page = await open('/tasks');
    expect(page.querySelector('td img')).toBeNull();
    expect(page.querySelector('td a')!.textContent).toBe(row.subject);
    expect(page.querySelector('footer')!.textContent).toContain('1 of 41');
  });

  it('keeps what is being typed when the projects arrive', async () => {
    let arrive!: (value: unknown) => void;
    answers['/api/document/Project'] = new Promise(resolve => (arrive = resolve));
    await TestBed.inject(Session).signIn('ann', 'secret', 'default');
    const harness = await RouterTestingHarness.create();
    void harness.navigateByUrl('/tasks');
    const page: HTMLElement = harness.fixture.nativeElement;
    const search = await vi.waitFor(() => page.querySelector<HTMLInputElement>('[type=search]') ?? Promise.reject(new Error('not yet')));
    search.value = 'evidence';
    search.dispatchEvent(new Event('input', { bubbles: true }));
    arrive([{ id: 'p1', name: 'Office', project_name: 'Office refit', status: 'Active' }]);
    await vi.waitFor(() => expect(requests.some(request => request.path.includes('query=evidence'))).toBe(true));
    expect(search.value).toBe('evidence');
  });

  it('opens a project’s tasks from its address', async () => {
    await open('/tasks?project=p1');
    expect(requests.some(request => request.path.startsWith('/api/task/portal/tasks') && request.path.includes('project=p1'))).toBe(true);
  });

  it('saves a task with the version it read', async () => {
    const page = await open('/tasks?task=TSK-1');
    const status = page.querySelector<HTMLSelectElement>('#task-status')!;
    status.value = 'Done';
    status.dispatchEvent(new Event('input', { bubbles: true }));
    status.dispatchEvent(new Event('change', { bubbles: true }));
    page.querySelector('form')!.dispatchEvent(new Event('submit', { cancelable: true }));
    await vi.waitFor(() => expect(requests.find(request => request.options?.method === 'PUT')).toBeDefined());
    const sent = requests.find(request => request.options?.method === 'PUT')!;
    expect(sent.path).toBe('/api/document/Task/TSK-1');
    expect(JSON.parse(sent.options!.body as string)).toEqual({ status: 'Done', priority: 'High', description: 'Old', version: 3 });
  });

  it('gives someone who may only read nothing to save or create', async () => {
    write = false;
    const page = await open('/tasks?task=TSK-1');
    expect(page.querySelector<HTMLSelectElement>('#task-status')!.disabled).toBe(true);
    expect(button(page, 'Save')).toBeUndefined();
    expect(page.textContent).not.toContain('New task');
  });

  it('goes back to sign-in and forgets the person when the session ends', async () => {
    const page = await open('/');
    answers['/api/document/Project'] = new BaobabApiError(401, {});
    await expect(TestBed.inject(Session).request('/api/document/Project')).rejects.toThrow();
    await vi.waitFor(() => expect(page.querySelector('[role=alert]')?.textContent).toContain('session ended'));
    expect(TestBed.inject(Session).user()).toBeNull();
    expect(TestBed.inject(Session).canWrite()).toBe(false);
    expect(page.textContent).not.toContain('Office refit');
  });

  it('calls only unfinished tasks late, and names a missing date', () => {
    expect(isLate({ status: 'Done', dueDate: '2000-01-01' })).toBe(false);
    expect(isLate({ status: 'Open', dueDate: '2000-01-01' })).toBe(true);
    expect(new Due().transform('invalid')).toBe('No due date');
  });
});
