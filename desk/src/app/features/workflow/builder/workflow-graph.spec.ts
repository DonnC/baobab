import { Line, Tables, WorkflowJson, deleteStep, describeGate, insertStep, layout, renameStep } from './workflow-graph';

const definition: WorkflowJson = {
  states: [
    { name: 'Draft', kind: 'draft' },
    { name: 'Branch', kind: 'review', approvers: { manager: 'maker' }, due: '2d' },
    { name: 'Committee', kind: 'review', approvers: { all_of: [{ group: 'Credit', need: 2 }, { role: 'Risk' }] }, on_overdue: { action: 'Reject' }, due: '5d' },
    { name: 'Board', kind: 'review', approvers: { role: 'Board', need: '51%' } },
    { name: 'Corrections', kind: 'corrections' },
    { name: 'Approved', kind: 'final' },
    { name: 'Rejected', kind: 'final', outcome: 'rejected' }
  ]
};
const line = (from: string, action: string, to: string, decision: Line['decision'], when: unknown[][] = []): Line =>
  ({ from, action, to, decision, when, reason: false, by: null });
const lines: Line[] = [
  line('Draft', 'Submit', 'Branch', 'move'),
  line('Branch', 'Approve', 'Committee', 'approve'),
  line('Committee', 'Approve', 'Board', 'approve', [['amount', '>', 1000000]]),
  line('Committee', 'Approve', 'Approved', 'approve'),
  line('Board', 'Approve', 'Approved', 'approve'),
  line('Committee', 'Return to branch', 'Branch', 'return'),
  line('Branch', 'Return for corrections', 'Corrections', 'return'),
  line('Corrections', 'Resubmit', 'Branch', 'move'),
  line('Committee', 'Reject', 'Rejected', 'reject')
];

describe('workflow graph', () => {
  it('lays forward moves out top-down and turns returns and rejects into badges', () => {
    const graph = layout(definition, lines, []);
    const at = (name: string) => graph.nodes.find(node => node.name === name)!;
    expect(at('Draft').y).toBeLessThan(at('Branch').y);
    expect(at('Committee').y).toBeLessThan(at('Board').y);
    expect(at('Approved').y).toBe(at('Rejected').y);
    expect(graph.edges.map(edge => edge.action)).toEqual(['Submit', 'Approve', 'Approve', 'Approve', 'Approve']);
    expect(graph.edges.find(edge => edge.when)?.when).toBe('amount > 1000000');
    expect(at('Committee').badges.map(badge => badge.action)).toEqual(['Return to branch', 'Reject']);
    expect(at('Committee').timed).toBe('after 5d: Reject');
    expect(at('Corrections').x).toBeGreaterThan(at('Branch').x);
    expect(at('Committee').who).toEqual(['Group · Credit · 2 needed', 'Role · Risk', 'all must agree']);
    expect(at('Rejected').outcome).toBe('rejected');
  });

  it('marks a step nothing leads to', () => {
    const graph = layout({ states: [...definition.states!, { name: 'Orphan', kind: 'review' }] }, lines, []);
    expect(graph.nodes.find(node => node.name === 'Orphan')!.problems).toContain('Nothing leads here');
  });

  it('describes managers, percentages and all', () => {
    expect(describeGate({ manager: 'maker' })).toEqual(["Manager · the maker's manager"]);
    expect(describeGate({ role: 'Board', need: '51%' })).toEqual(['Role · Board · 51%']);
    expect(describeGate({ group: 'Ops', need: 'all' })).toEqual(['Group · Ops · all']);
  });

  it('inserts, renames and deletes steps in the tables', () => {
    const tables: Tables = {
      steps: [{ step_name: 'Draft', kind: 'Draft' }, { step_name: 'Review', kind: 'Review' }, { step_name: 'Approved', kind: 'Final' }],
      approvers: [{ step: 'Review', who: 'role:Lead' }],
      moves: [{ from_steps: ['Draft'], to_step: 'Review', action: 'Submit' }, { from_steps: ['Review'], to_step: 'Approved', action: 'Approve' }]
    };
    const forward: Line[] = [line('Draft', 'Submit', 'Review', 'move'), line('Review', 'Approve', 'Approved', 'approve')];
    const inserted = insertStep(tables, 'Review', forward);
    expect(inserted.steps.map(step => step.step_name)).toEqual(['Draft', 'Review', 'New step', 'Approved']);
    expect(inserted.moves).toContainEqual({ from_steps: ['New step'], to_step: 'Approved', action: 'Approve' });
    expect(inserted.moves).toContainEqual({ from_steps: ['Review'], to_step: 'New step', action: 'Approve' });

    const renamed = renameStep(tables, 'Review', 'Lead review');
    expect(renamed.approvers[0].step).toBe('Lead review');
    expect(renamed.moves[0].to_step).toBe('Lead review');

    const deleted = deleteStep(tables, 'Review');
    expect(deleted.approvers).toEqual([]);
    expect(deleted.moves).toEqual([{ from_steps: ['Draft'], to_step: 'Approved', action: 'Submit' }]);
  });
});
