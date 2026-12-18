import { TestBed } from '@angular/core/testing';
import { loaded } from '../../../testing/time';
import { signal } from '@angular/core';
import { of, throwError, Subject } from 'rxjs';
import { ActivatedRoute, convertToParamMap } from '@angular/router';
import { AutomationComponent } from './automation.component';
import { AutomationService } from './automation.service';

describe('Automation management', () => {
  const summary = { id: 'run-1', workflow: 'synthetic', version: '1', state: 'PAUSED', control: 'PAUSE', node: 'lookup', createdAt: '2026-11-29T10:00:00Z', updatedAt: '', reason: null, revision: 1, pendingDeliveries: 0 };
  const run = { ...summary, resource: null, definition: { name: 'synthetic', version: '1', nodes: { lookup: { outcomes: { FOUND: 'done' } } } }, deliveries: [], history: [] };
  function setup(operate = true, linkedRun?: string) {
    const api = { access: signal({ enabled: true, read: true, operate }), overview: () => of({ total: 90, states: { PAUSED: 1 }, last24Hours: 3, completionRate: 80, nativeImplementations: 1, workers: [], bots: [{ name: 'synthetic', version: '1', runtime: 'python', steps: 1, runs: 90 }] }), fileUrl: (id: string) => '/api/core/files/' + id + '/download', list: vi.fn().mockReturnValue(of([summary])), definitions: () => of([run.definition]), read: () => of(run), action: vi.fn().mockReturnValue(of(run)), submit: vi.fn().mockReturnValue(of(run)), registerBot: vi.fn().mockReturnValue(of({})) };
    TestBed.configureTestingModule({ imports: [AutomationComponent], providers: [{ provide: AutomationService, useValue: api },
        { provide: ActivatedRoute, useValue: { snapshot: { queryParamMap: convertToParamMap(linkedRun ? { run: linkedRun } : {}) } } }] });
    const fixture = TestBed.createComponent(AutomationComponent);
    fixture.detectChanges();
    return { fixture, api };
  }
  it('opens an SDK management URL and respects a manually collapsed inspector afterward', async () => {
    const { fixture } = setup(true, 'run-1');
    await loaded(fixture);
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('aside')).not.toBeNull();
    fixture.nativeElement.querySelector('[aria-label="Close run details"]').click();
    fixture.nativeElement.querySelector('[aria-label="Refresh automation"]').click();
    await loaded(fixture);
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('aside')).toBeNull();
  });
  it('loads rows and requires confirmation before issuing controls', async () => {
    const { fixture, api } = setup();
    await loaded(fixture);
    fixture.detectChanges();
    (fixture.nativeElement.querySelector('tbody button') as HTMLButtonElement).click();
    await loaded(fixture);
    fixture.detectChanges();
    const pause = [...fixture.nativeElement.querySelectorAll('button')].find((b: any) => b.textContent.trim() === 'Pause') as HTMLButtonElement;
    pause.click();
    fixture.detectChanges();
    expect(api.action).not.toHaveBeenCalled();
    const confirm = [...fixture.nativeElement.querySelectorAll('button')].find((b: any) => b.textContent.trim() === 'Confirm') as HTMLButtonElement;
    confirm.click();
    await loaded(fixture);
    expect(api.action).toHaveBeenCalledWith('run-1', 'control/PAUSE', {});
  });
  it('publishes an external bot from its descriptor', async () => {
    const { fixture, api } = setup();
    await loaded(fixture);
    fixture.detectChanges();
    const bots = [...fixture.nativeElement.querySelectorAll('[role=tab]')].find((b: any) => b.textContent.trim() === 'bots') as HTMLButtonElement;
    bots.click();
    fixture.detectChanges();
    (fixture.nativeElement.querySelector('[aria-label="Add external bot"]') as HTMLButtonElement).click();
    fixture.detectChanges();
    const component = fixture.componentInstance as any;
    component.bot.descriptor().value.set('{"name":"invoice-bot","version":"1","start":"read","nodes":{"read":{"implementation":"read","outcomes":{"DONE":"done"}}},"ends":["done"]}');
    component.bot.principal().value.set('bot@example.org');
    await component.registerBot();
    expect(api.registerBot).toHaveBeenCalledWith(expect.objectContaining({ name: 'invoice-bot' }), 'bot@example.org', 'python');
  });
  it('refuses a descriptor that is not JSON before calling the server', async () => {
    const { fixture, api } = setup();
    await loaded(fixture);
    const component = fixture.componentInstance as any;
    component.bot.descriptor().value.set('not json');
    component.bot.principal().value.set('bot@example.org');
    await component.registerBot();
    fixture.detectChanges();
    expect(api.registerBot).not.toHaveBeenCalled();
    expect(fixture.nativeElement.textContent).toContain('valid JSON');
  });
  it('keeps pagination visible and never shows write actions to a viewer', async () => {
    const { fixture } = setup(false);
    await loaded(fixture);
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('footer')).not.toBeNull();
    expect(fixture.nativeElement.textContent).not.toContain('New run');
    const previous = [...fixture.nativeElement.querySelectorAll('button')].find((b: any) => b.textContent.trim() === 'Previous') as HTMLButtonElement;
    expect(previous.disabled).toBe(true);
  });
  it('surfaces failed reads without leaving a loading state', async () => {
    const { fixture, api } = setup();
    await loaded(fixture);
    api.list.mockReturnValue(throwError(() => ({ error: { detail: 'Read denied' } })));
    fixture.detectChanges();
    fixture.nativeElement.querySelector('[aria-label="Refresh automation"]').click();
    await loaded(fixture);
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('[role="alert"]').textContent).toContain('Read denied');
  });
  it('discards a pending inspector response when access or tenant context resets', async () => {
    const { fixture, api } = setup();
    await loaded(fixture);
    fixture.detectChanges();
    const pending = new Subject<typeof run>();
    api.read = () => pending.asObservable();
    fixture.nativeElement.querySelector('tbody tr').click();
    api.access.set({ enabled: false, read: false, operate: false });
    fixture.detectChanges();
    pending.next(run);
    pending.complete();
    await loaded(fixture);
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('aside')).toBeNull();
  });
  it('opens from the whole row, collapses the inspector, and shows tenant-wide metrics', async () => {
    const { fixture } = setup();
    await loaded(fixture);
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('90');
    expect(fixture.nativeElement.querySelector('aside')).toBeNull();
    fixture.nativeElement.querySelector('tbody tr td:nth-child(2)').click();
    await loaded(fixture);
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('aside')).not.toBeNull();
    fixture.nativeElement.querySelector('[aria-label="Close run details"]').click();
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('aside')).toBeNull();
    fixture.nativeElement.querySelector('[aria-label="Open run details"]').click();
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('aside')).not.toBeNull();
  });
  it('shows step resources and operator outputs as escaped text, but hides payloads from viewers', async () => {
    for (const operate of [true, false]) {
      TestBed.resetTestingModule();
      const { fixture, api } = setup(operate);
      api.read = () => of({ ...run, outputs: { lookup: { sessionId: '<script>not-html</script>' } },
        checkpoint: { stage: 'verified' }, definition: { ...run.definition,
          nodes: { lookup: { outcomes: { FOUND: 'done' }, resource: 'shared-browser' } } } });
      await loaded(fixture);
      fixture.detectChanges();
      fixture.nativeElement.querySelector('tbody button').click();
      await loaded(fixture);
      fixture.detectChanges();
      expect(fixture.nativeElement.textContent).toContain('shared-browser');
      expect(fixture.nativeElement.textContent.includes('not-html')).toBe(operate);
      expect(fixture.nativeElement.querySelector('script')).toBeNull();
      fixture.destroy();
    }
  });
  it('submits verified reconciliation output only after evidence and confirmation', async () => {
    const { fixture, api } = setup();
    api.read = () => of({ ...run, state: 'RECONCILING' });
    await loaded(fixture);
    fixture.detectChanges();
    fixture.nativeElement.querySelector('tbody button').click();
    await loaded(fixture);
    fixture.detectChanges();
    const reconcile = [...fixture.nativeElement.querySelectorAll('button')].find((b: any) => b.textContent.trim() === 'Reconcile effect') as HTMLButtonElement;
    reconcile.click();
    fixture.detectChanges();
    await loaded(fixture);
    fixture.detectChanges();
    for (const [selector, value] of [['[name="decision.evidence"]', 'Target lookup verified'], ['[name="decision.outcome"]', 'FOUND'], ['[name="decision.output"]', '{"reference":"verified-001"}']]) {
      const field = fixture.nativeElement.querySelector(selector) as HTMLInputElement;
      field.value = value;
      field.dispatchEvent(new Event('input'));
    }
    await loaded(fixture);
    fixture.detectChanges();
    const confirm = [...fixture.nativeElement.querySelectorAll('button')].find((b: any) => b.textContent.trim() === 'Confirm') as HTMLButtonElement;
    confirm.click();
    await loaded(fixture);
    expect(api.action).toHaveBeenCalledWith('run-1', 'reconcile', expect.objectContaining({ effectConfirmed: true, result: expect.objectContaining({ code: 'FOUND', output: { reference: 'verified-001' } }) }));
  });
});
