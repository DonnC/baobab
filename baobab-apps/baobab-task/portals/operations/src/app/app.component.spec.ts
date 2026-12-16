import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { AppComponent, TaskRow } from './app.component';

describe('Task Operations portal', () => {
  it('names task selectors explicitly for assistive technologies and browser automation', () => {
    const f = TestBed.createComponent(AppComponent),
      a = f.componentInstance;
    a.detail.set({
      name: 'TSK-1',
      subject: 'Review',
      status: 'Open',
      priority: 'High',
    });
    f.detectChanges();
    expect(
      f.nativeElement
        .querySelector('select[name="editStatus"]')
        .getAttribute('aria-label'),
    ).toBe('Status');
    expect(
      f.nativeElement
        .querySelector('select[name="editPriority"]')
        .getAttribute('aria-label'),
    ).toBe('Priority');
  });
  it('clears workspace records and filters when signing out', async () => {
    const f = TestBed.createComponent(AppComponent),
      a = f.componentInstance;
    f.detectChanges();
    a.user.set({
      id: '1',
      username: 'tester',
      tenantId: 'default',
      roles: [],
      metadata: {},
    });
    a.summary.set({
      total: 100,
      done: 25,
      active: 75,
      overdue: 3,
      blocked: 2,
      projects: 6,
      generatedAt: '',
    });
    a.query = 'old private search';
    a.project = 'old-project';
    spyOn(a.api, 'logout').and.resolveTo();
    await a.logout();
    expect(a.user()).toBeNull();
    expect(a.summary()).toBeNull();
    expect(a.page().items).toEqual([]);
    expect(a.query).toBe('');
    expect(a.project).toBe('');
  });
  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [AppComponent],
      providers: [provideRouter([])],
    }).compileComponents();
  });
  it('starts at a real login boundary', () => {
    const f = TestBed.createComponent(AppComponent);
    f.detectChanges();
    expect(f.nativeElement.textContent).toContain('Welcome to your workspace');
    expect(f.componentInstance.user()).toBeNull();
    expect(f.nativeElement.querySelector('.metrics')).toBeNull();
  });
  it('offers Baobab sign-in only when an application is set up for it', () => {
    const f = TestBed.createComponent(AppComponent),
      a = f.componentInstance;
    f.detectChanges();
    expect(f.nativeElement.textContent).not.toContain('Sign in with Baobab');
    a.clientId.set('default.app');
    f.detectChanges();
    const redirect = spyOn(a.api, 'signInWithBaobab').and.resolveTo();
    f.nativeElement.querySelector('button.secondary').click();
    expect(redirect).toHaveBeenCalledWith({ clientId: 'default.app' });
  });
  it('keeps offering Baobab sign-in after one fails', async () => {
    const a = TestBed.createComponent(AppComponent).componentInstance;
    spyOn(a.api, 'finishSignIn').and.rejectWith(new Error('Tick it under May See'));
    spyOn(a.api, 'request').and.resolveTo({ client_id: 'default.app' });
    await a.ngOnInit();
    expect(a.error()).toContain('May See');
    expect(a.clientId()).toBe('default.app');
  });
  it('uses server totals rather than one queue page', () => {
    const a = TestBed.createComponent(AppComponent).componentInstance;
    a.summary.set({
      total: 100,
      done: 25,
      active: 75,
      overdue: 3,
      blocked: 2,
      projects: 6,
      generatedAt: '',
    });
    expect(a.completion()).toBe(25);
  });
  it('does not mark a completed task as late', () => {
    const a = TestBed.createComponent(AppComponent).componentInstance;
    expect(
      a.late({ status: 'Done', dueDate: '2000-01-01' } as TaskRow),
    ).toBeFalse();
    expect(
      a.late({ status: 'Open', dueDate: '2000-01-01' } as TaskRow),
    ).toBeTrue();
  });
  it('escapes task titles through Angular interpolation', () => {
    const f = TestBed.createComponent(AppComponent),
      a = f.componentInstance;
    a.user.set({
      id: '1',
      username: 'tester',
      tenantId: 'default',
      roles: [],
      metadata: {},
    });
    a.page.set({
      items: [
        {
          id: '1',
          name: 'TSK-1',
          subject: '<img src=x onerror=alert(1)>',
          status: 'Open',
          priority: 'High',
          dueDate: null,
          projectId: null,
          projectName: null,
          modifiedAt: null,
        },
      ],
      total: 1,
      offset: 0,
      limit: 25,
    });
    f.detectChanges();
    expect(f.nativeElement.querySelector('.focus-row img')).toBeNull();
    expect(f.nativeElement.textContent).toContain(
      '<img src=x onerror=alert(1)>',
    );
  });
  it('saves via the document lifecycle API', async () => {
    const a = TestBed.createComponent(AppComponent).componentInstance;
    a.detail.set({
      name: 'TSK-1',
      subject: 'Review',
      status: 'Open',
      priority: 'Medium',
    });
    a.canWrite.set(true);
    a.editStatus = 'Done';
    a.editPriority = 'High';
    a.editDescription = 'Approved';
    const save = spyOn(a.api, 'saveDocument').and.resolveTo({
      name: 'TSK-1',
      status: 'Done',
    });
    spyOn(a, 'refresh').and.resolveTo();
    await a.saveTask();
    expect(save).toHaveBeenCalledWith('Task', 'TSK-1', {
      status: 'Done',
      priority: 'High',
      description: 'Approved',
    });
  });
  it('blocks saves for read-only access', async () => {
    const a = TestBed.createComponent(AppComponent).componentInstance;
    a.detail.set({
      name: 'TSK-1',
      subject: 'Review',
      status: 'Open',
      priority: 'Medium',
    });
    const save = spyOn(a.api, 'saveDocument');
    await a.saveTask();
    expect(save).not.toHaveBeenCalled();
  });
  it('formats timestamps readably', () => {
    const a = TestBed.createComponent(AppComponent).componentInstance,
      now = new Date().toISOString();
    expect(a.relative(now)).toBe('Just now');
    expect(a.timestamp(now)).not.toContain(now);
    expect(a.due('invalid')).toBe('No due date');
  });
});
