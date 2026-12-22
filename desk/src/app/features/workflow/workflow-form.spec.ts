import { signal } from '@angular/core';

import { JOURNEY_LABEL, journeyText, registerWorkflowButtons, workflowIntro } from './workflow-form';
import { WorkflowStatus } from './workflow.service';

function status(overrides: Partial<WorkflowStatus> = {}): WorkflowStatus {
  return {
    workflow: 'Purchase Approval', version: 1, state: 'Committee', kind: 'review', round: 1, revision: 1, step: 's1',
    since: null, due: null, status: 'Active', outcome: null, help: 'Two members approve.',
    needed: [{ who: 'Purchase Committee', need: 2, done: 1 }], my_part: 'approver', why: null,
    actions: [{ action: 'Approve', decision: 'approve', reason: false, help: null },
      { action: 'Reject', decision: 'reject', reason: true, help: null }],
    returned: null, ...overrides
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
    const owned = registerWorkflowButtons(frm as never, status(), new Set(), async () => undefined, async () => undefined);
    expect(frm.customButtons().map(button => button.label)).toEqual(['App button', 'Approve', 'Reject', JOURNEY_LABEL]);
    expect(frm.customButtons()[2].type).toBe('danger');
    expect(frm.intro.text).toContain('Waiting for Purchase Committee 1 of 2');

    registerWorkflowButtons(frm as never, status({ actions: [] }), owned, async () => undefined, async () => undefined);
    expect(frm.customButtons().map(button => button.label)).toEqual(['App button', JOURNEY_LABEL]);
  });

  it('removes its buttons and intro when there is no workflow', () => {
    const frm = fakeForm();
    const owned = registerWorkflowButtons(frm as never, status(), new Set(), async () => undefined, async () => undefined);
    registerWorkflowButtons(frm as never, null, owned, async () => undefined, async () => undefined);
    expect(frm.customButtons().map(button => button.label)).toEqual(['App button']);
    expect(frm.intro.text).toBeNull();
  });

  it('explains why the reader cannot act and shows a return', () => {
    expect(workflowIntro(status({ why: 'You submitted this request.' })).text).toContain('You submitted this request.');
    const returned = workflowIntro(status({ kind: 'corrections', returned: { by: 'ann@example.org', reason: 'Fix the amount', from: 'Committee' } }));
    expect(returned.color).toBe('orange');
    expect(returned.text).toContain('Fix the amount');
    expect(workflowIntro(status({ status: 'Done', state: 'Rejected', outcome: 'rejected' })).color).toBe('red');
  });

  it('lists the journey round by round', () => {
    const text = journeyText({ more: false, steps: [
      { step: 'a', state: 'Manager Approval', round: 1, revision: 1, status: 'Done', outcome: 'approved', entered: '2026-12-22T08:00:00Z',
        closed: '2026-12-22T09:00:00Z', decisions: [{ by: 'm@example.org', action: 'Approve', decision: 'approve', reason: null, at: '2026-12-22T09:00:00Z' }] },
      { step: 'b', state: 'Manager Approval', round: 2, revision: 1, status: 'Open', outcome: null, entered: '2026-12-22T10:00:00Z', closed: null, decisions: [] }
    ] });
    expect(text.split('\n').filter(line => line.startsWith('Round'))).toEqual(['Round 1', 'Round 2']);
    expect(text).toContain('m@example.org: Approve');
    expect(text).toContain(', open');
  });
});
