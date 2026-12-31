import { signal } from '@angular/core';

import { registerWorkflowButtons, workflowIntro } from './workflow-form';
import { WorkflowStatus } from './workflow.service';

function status(overrides: Partial<WorkflowStatus> = {}): WorkflowStatus {
  return {
    workflow: 'Purchase Approval', version: 1, state: 'Committee', kind: 'review', round: 1, revision: 1, step: 's1',
    since: null, due: null, status: 'Active', outcome: null, help: 'Two members approve.',
    needed: [{ who: 'Purchase Committee', need: 2, done: 1 }], my_part: 'approver', why: null,
    actions: [{ action: 'Approve', decision: 'approve', reason: false, help: null },
      { action: 'Reject', decision: 'reject', reason: true, help: null }],
    returned: null, held: null, on_behalf_of: null, manage: [], ...overrides
  };
}

function fakeForm() {
  const customButtons = signal<{ label: string; type?: string }[]>([{ label: 'App button' }]);
  const intro: { text: string | null; color?: string } = { text: null };
  return {
    intro,
    customButtons,
    add_custom_button: (label: string, _action: unknown, type?: string) => customButtons.update(list => [...list, { label, type }]),
    set_intro: (text: string | null, color?: string) => { intro.text = text; intro.color = color; }
  };
}

describe('workflow form', () => {
  it('says what a step waits for and keeps app buttons', () => {
    const frm = fakeForm();
    const owned = registerWorkflowButtons(frm as never, status(), new Set(), async () => undefined);
    expect(frm.customButtons().map(button => button.label)).toEqual(['App button', 'Approve', 'Reject']);
    expect(frm.customButtons()[2].type).toBe('danger');
    expect(frm.intro.text).toContain('Waiting for Purchase Committee (1 approved so far)');

    registerWorkflowButtons(frm as never, status({ actions: [] }), owned, async () => undefined);
    expect(frm.customButtons().map(button => button.label)).toEqual(['App button']);
  });

  it('removes its buttons and intro when there is no workflow', () => {
    const frm = fakeForm();
    const owned = registerWorkflowButtons(frm as never, status(), new Set(), async () => undefined);
    registerWorkflowButtons(frm as never, null, owned, async () => undefined);
    expect(frm.customButtons().map(button => button.label)).toEqual(['App button']);
    expect(frm.intro.text).toBeNull();
  });

  it('explains why the reader cannot act and shows a return', () => {
    expect(workflowIntro(status({ why: 'You submitted this request.' })).text).toContain('You submitted this request.');
    // What it waits for is said once, with one date style.
    const waiting = workflowIntro(status({ why: 'Waiting for 2 of Purchase Committee.', due: '2099-12-26T10:00:00' })).text;
    expect(waiting).toBe('Committee · Waiting for Purchase Committee (1 approved so far) · due 26 Dec 2099, 10:00 · Two members approve.');
    expect(workflowIntro(status({ due: '2020-01-02T09:30:00' })).text).toContain('overdue since 2 Jan 2020, 09:30');
    const returned = workflowIntro(status({ kind: 'corrections', returned: { by: 'ann@example.org', reason: 'Fix the amount', from: 'Committee' } }));
    expect(returned.color).toBe('orange');
    expect(returned.text).toContain('Fix the amount');
    expect(workflowIntro(status({ status: 'Done', state: 'Rejected', outcome: 'rejected' })).color).toBe('red');
  });

  it('adds Hold and Reassign for managers, and says who a delegate decides for', () => {
    const frm = fakeForm();
    registerWorkflowButtons(frm as never, status({ manage: ['Hold', 'Reassign'], on_behalf_of: 'bob@example.org' }), new Set(), async () => undefined);
    expect(frm.customButtons().map(button => button.label)).toEqual(['App button', 'Approve', 'Reject', 'Hold', 'Reassign']);
    expect(frm.intro.text).toContain('You decide for bob@example.org');
    const held = workflowIntro(status({ held: { since: '2026-12-22T10:00:00Z', reason: 'Budget', by: 'admin' }, why: 'On hold: Budget' }));
    expect(held.color).toBe('gray');
    expect(held.text).toContain('On hold: Budget');
  });
});
