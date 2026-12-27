import { Line, Tables, WorkflowJson, addLine, deleteLine, deleteStep, describeGate, insertStep, layout, renameStep } from './workflow-graph';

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
  it('lays forward moves out top-down and draws returns and rejects as their own lines', () => {
    const graph = layout(definition, lines, []);
    const at = (name: string) => graph.nodes.find(node => node.name === name)!;
    expect(at('Draft').y).toBeLessThan(at('Branch').y);
    expect(at('Committee').y).toBeLessThan(at('Board').y);
    expect(at('Approved').y).toBe(at('Rejected').y);
    expect(graph.edges.map(edge => `${edge.action}:${edge.kind}`)).toEqual(['Submit:forward', 'Approve:forward', 'Approve:forward',
      'Approve:forward', 'Approve:forward', 'Return to branch:back', 'Return for corrections:back', 'Resubmit:back', 'Reject:reject']);
    expect(graph.edges.find(edge => edge.when)?.when).toBe('amount > 1000000');
    const back = graph.edges.find(edge => edge.action === 'Return to branch')!;
    expect([back.source, back.target]).toEqual([`${at('Committee').id}-rout`, `${at('Branch').id}-right`]);
    // Corrections sit left of and below the step that returns work: the return drops in, the way back runs up the outside.
    expect(graph.edges.find(edge => edge.action === 'Return for corrections')!.target).toBe(`${at('Corrections').id}-right`);
    const resubmit = graph.edges.find(edge => edge.action === 'Resubmit')!;
    expect([resubmit.source, resubmit.target]).toEqual([`${at('Corrections').id}-lout`, `${at('Branch').id}-left`]);
    expect(Math.min(...resubmit.waypoints.map(point => point.x))).toBeLessThan(at('Corrections').x);
    expect(at('Committee').timed).toBe('if overdue, presses Reject');
    expect(at('Corrections').x).toBeLessThan(at('Branch').x);
    expect(at('Corrections').y).toBeGreaterThan(at('Branch').y);
    expect(Math.min(...graph.nodes.map(node => node.x))).toBeGreaterThanOrEqual(0);
    expect(at('Committee').who).toEqual(['Group · Credit · 2 needed', 'Role · Risk', 'all must agree']);
    expect(at('Rejected').outcome).toBe('rejected');
    // An end step that does not say how it ends is never guessed from its name.
    expect(at('Approved').outcome).toBeNull();
  });

  it('marks a step nothing leads to', () => {
    const graph = layout({ states: [...definition.states!, { name: 'Orphan', kind: 'review' }] }, lines, []);
    expect(graph.nodes.find(node => node.name === 'Orphan')!.y).toBeGreaterThan(0);
  });

  it('puts the server warnings on their card and keeps bends and chosen sides per button', () => {
    const graph = layout(definition, lines, [], {}, { 'Committee|Return to branch|Branch': { points: [{ x: 5, y: 6 }], target: 'left' } },
      [{ step: 'Board', message: 'Board has no due time' }, { step: null, message: 'Nothing ends approved' }]);
    expect(graph.nodes.find(node => node.name === 'Board')!.warnings).toEqual(['Board has no due time']);
    const back = graph.edges.find(edge => edge.action === 'Return to branch')!;
    expect(back.waypoints).toEqual([{ x: 5, y: 6 }]);
    expect(back.target).toBe(`${graph.nodes.find(node => node.name === 'Branch')!.id}-left`);
  });

  it('keeps a dragged step where it was put', () => {
    const graph = layout(definition, lines, [], { Board: { x: 900, y: 40 } });
    expect(graph.nodes.find(node => node.name === 'Board')).toEqual(expect.objectContaining({ x: 900, y: 40 }));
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

    expect(addLine(tables, 'Review', 'Draft').moves.at(-1)).toEqual({ from_steps: ['Review'], to_step: 'Draft', action: 'Approve' });
    expect(deleteLine(tables, 'Review', 'Approved', 'Approve').moves).toEqual([tables.moves[0]]);

    const deleted = deleteStep(tables, 'Review');
    expect(deleted.approvers).toEqual([]);
    expect(deleted.moves).toEqual([{ from_steps: ['Draft'], to_step: 'Approved', action: 'Submit' }]);
  });

  it('passes lines on to the forward step, never to a rejection, when a step is deleted', () => {
    const tables: Tables = {
      steps: [{ step_name: 'Manager', kind: 'Review' }, { step_name: 'Finance', kind: 'Review' },
        { step_name: 'Approved', kind: 'Final', outcome: 'Approved' }, { step_name: 'Rejected', kind: 'Final', outcome: 'Rejected' }],
      approvers: [],
      moves: [{ from_steps: ['Manager'], to_step: 'Finance', action: 'Approve' }, { from_steps: ['Finance'], to_step: 'Rejected', action: 'Reject' },
        { from_steps: ['Finance'], to_step: 'Approved', action: 'Approve' }]
    };
    expect(deleteStep(tables, 'Finance').moves).toEqual([{ from_steps: ['Manager'], to_step: 'Approved', action: 'Approve' }]);
    const split: Tables = { ...tables, moves: [tables.moves[0], { from_steps: ['Finance'], to_step: 'Rejected', action: 'Reject' }] };
    expect(deleteStep(split, 'Finance').moves).toEqual([]);
  });
});

describe('workflow graph lanes', () => {
  it('routes a line that would pass behind a card round the side, clear of every card', () => {
    const json: WorkflowJson = { states: [
      { name: 'Draft', kind: 'draft' },
      { name: 'Own', kind: 'review', approvers: { role: 'A' } },
      { name: 'Receiving', kind: 'review', approvers: { role: 'B' } },
      { name: 'Approved', kind: 'final' },
      { name: 'Rejected', kind: 'final', outcome: 'rejected' }
    ] };
    const graph = layout(json, [
      line('Draft', 'Submit', 'Own', 'move'), line('Own', 'Approve', 'Receiving', 'approve'),
      line('Own', 'Reject', 'Rejected', 'reject'), line('Receiving', 'Approve', 'Approved', 'approve'),
      line('Receiving', 'Reject', 'Rejected', 'reject')
    ], []);
    const node = (name: string) => graph.nodes.find(entry => entry.name === name)!;
    const skip = graph.edges.find(edge => edge.fromStep === 'Own' && edge.action === 'Reject')!;
    expect(skip.waypoints.length).toBeGreaterThan(0);
    const lane = skip.waypoints[0].x;
    // The lane is beside the card it passes, not through it.
    expect(lane >= node('Receiving').x + 260 || lane <= node('Receiving').x).toBe(true);
    // A line to the next row with nothing in between stays a straight drop.
    expect(graph.edges.find(edge => edge.fromStep === 'Own' && edge.action === 'Approve')!.waypoints).toEqual([]);
  });
});
