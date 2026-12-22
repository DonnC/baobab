/**
 * The visual builder's model. It draws a workflow from its JSON definition, the one shape every way of editing ends in
 * (the guided tables, the JSON editor, an app's file, the assistant), and edits only the guided tables' rows, which
 * the server compiles to that JSON. Nothing here decides what a move means: the server sends each move's decision.
 */

export interface StepRow { step_name: string; kind: string; combine?: string; due?: string; editable_fields?: string[] | string;
  help?: string; remind_before?: string; escalate_to?: string; overdue_action?: string; [key: string]: unknown; }
export interface ApproverRow { step: string; who?: string; person?: string; how_many?: string; count_rejections?: boolean | number; [key: string]: unknown; }
export interface MoveRow { from_steps: string[]; to_step: string; action: string; needs_reason?: boolean | number; only_maker?: boolean | number;
  when_field?: string; when_operator?: string; when_value?: string; after?: string; help?: string; [key: string]: unknown; }
export interface Tables { steps: StepRow[]; approvers: ApproverRow[]; moves: MoveRow[]; }

export type Decision = 'approve' | 'reject' | 'return' | 'move';
export interface Line { from: string; action: string; to: string; decision: Decision; when: unknown[][]; reason: boolean; by: string | null; }
export interface Compiled { definition: WorkflowJson | null; lines: Line[]; problems: string[]; }

export interface StateJson { name: string; kind: string; due?: string; approvers?: Record<string, unknown>; outcome?: string;
  remind_before?: string; on_overdue?: { action?: string }; }
export interface WorkflowJson { workflow?: string; document?: string; states?: StateJson[]; }

export interface Badge { action: string; to: string; decision: Decision; }
export interface GraphNode {
  id: string; name: string; kind: string; x: number; y: number;
  /** Who decides, one short line each: "Role · Credit Committee 2", "the maker's manager". */
  who: string[];
  due: string | null; timed: string | null; outcome: string | null;
  /** Returns, rejects and timed actions: labels on the card, not lines. */
  badges: Badge[];
  problems: string[];
}
export interface GraphEdge { id: string; from: string; to: string; action: string; when: string | null; }
export interface Graph { nodes: GraphNode[]; edges: GraphEdge[]; width: number; height: number; }

export const CARD_WIDTH = 260;
const COLUMN = 300;
const ROW = 200;

/** Lays a workflow out top-down from its first step: forward moves are lines, everything else is a badge. */
export function layout(definition: WorkflowJson | null, lines: Line[], problems: string[]): Graph {
  const states = definition?.states ?? [];
  if (!states.length) return { nodes: [], edges: [], width: 0, height: 0 };
  const byName = new Map(states.map(state => [state.name, state]));
  const kind = (name: string) => byName.get(name)?.kind ?? '';
  const first = states.find(state => state.kind === 'draft') ?? states[0];

  // Depth from the first step along forward moves; corrections and finals are placed afterwards.
  const depth = new Map<string, number>([[first.name, 0]]);
  const queue = [first.name];
  while (queue.length) {
    const from = queue.shift()!;
    for (const line of lines) {
      if (line.from !== from || depth.has(line.to) || !forward(line, kind)) continue;
      if (kind(line.to) === 'final' || kind(line.to) === 'corrections') continue;
      depth.set(line.to, depth.get(from)! + 1);
      queue.push(line.to);
    }
  }
  const deepest = Math.max(...depth.values());
  const finalRow = deepest + 1;
  for (const state of states) if (state.kind === 'final') depth.set(state.name, finalRow);
  const unreached = states.filter(state => !depth.has(state.name) && state.kind !== 'corrections');
  unreached.forEach(state => depth.set(state.name, finalRow + 1));

  const rows = new Map<number, StateJson[]>();
  for (const state of states) {
    if (state.kind === 'corrections') continue;
    const row = depth.get(state.name)!;
    rows.set(row, [...(rows.get(row) ?? []), state]);
  }
  const widest = Math.max(1, ...[...rows.values()].map(row => row.length));
  const centre = ((widest - 1) * COLUMN) / 2;
  const position = new Map<string, { x: number; y: number }>();
  for (const [row, members] of rows)
    members.forEach((state, i) => position.set(state.name, { x: centre + (i - (members.length - 1) / 2) * COLUMN, y: row * ROW }));

  // Corrections sit to the right of the first step that sends work to them.
  let right = centre + ((widest + 1) / 2) * COLUMN;
  for (const state of states.filter(entry => entry.kind === 'corrections')) {
    const sender = lines.find(line => line.to === state.name && position.has(line.from));
    position.set(state.name, { x: right, y: sender ? position.get(sender.from)!.y : 0 });
    right += COLUMN / 2;
  }

  const id = (name: string) => `s${states.findIndex(state => state.name === name)}`;
  const edges: GraphEdge[] = [];
  const badges = new Map<string, Badge[]>();
  lines.forEach((line, i) => {
    const drawn = forward(line, kind) && (depth.get(line.to) ?? -1) > (depth.get(line.from) ?? 0) && kind(line.to) !== 'corrections'
      && byName.get(line.to)?.outcome !== 'rejected' && !/reject/i.test(line.to);
    if (drawn) edges.push({ id: `e${i}`, from: id(line.from), to: id(line.to), action: line.action, when: whenText(line.when) });
    else badges.set(line.from, [...(badges.get(line.from) ?? []), { action: line.action, to: line.to, decision: line.decision }]);
  });

  const nodes = states.map(state => {
    const at = position.get(state.name)!;
    const own = problems.filter(problem => problem.includes(`"${state.name}"`) || problem.includes(` ${state.name}:`) || problem.startsWith(`${state.name}:`));
    return {
      id: id(state.name), name: state.name, kind: state.kind, x: at.x, y: at.y,
      who: state.approvers ? describeGate(state.approvers) : [],
      due: state.due ?? null,
      timed: state.on_overdue?.action ? `after ${state.due ?? 'due'}: ${state.on_overdue.action}` : null,
      outcome: state.kind === 'final' ? (state.outcome ?? (/reject/i.test(state.name) ? 'rejected' : 'approved')) : null,
      badges: badges.get(state.name) ?? [],
      problems: unreached.includes(state) ? [...own, 'Nothing leads here'] : own
    };
  });
  const width = Math.max(...nodes.map(node => node.x)) + CARD_WIDTH;
  const height = Math.max(...nodes.map(node => node.y)) + ROW;
  return { nodes, edges, width, height };
}

/** Approvals and plain moves go forward; returns and rejects never do. */
function forward(line: Line, kind: (name: string) => string): boolean {
  return (line.decision === 'approve' || line.decision === 'move') && kind(line.from) !== 'corrections';
}

export function whenText(when: unknown[][] | undefined): string | null {
  if (!when?.length) return null;
  return when.map(condition => condition.map(part => String(part)).join(' ')).join(' and ');
}

const KINDS: Record<string, string> = { role: 'Role', group: 'Group', user: 'Person', field: 'Person in', rule: 'Rule', manager: 'Manager' };

/** One line per approver group, in words: "Role · Credit Committee 2 of", "Manager · the maker's", joined by all/any. */
export function describeGate(gate: Record<string, unknown>): string[] {
  for (const group of ['all_of', 'any_of'] as const) {
    const children = gate[group];
    if (Array.isArray(children)) {
      const lines = children.flatMap(child => describeGate(child as Record<string, unknown>));
      return lines.length > 1 ? [...lines, group === 'all_of' ? 'all must agree' : 'any one group'] : lines;
    }
  }
  const need = gate['need'] === undefined ? '1' : String(gate['need']);
  for (const [key, label] of Object.entries(KINDS)) {
    if (gate[key] === undefined) continue;
    const value = key === 'manager' ? (gate[key] === 'maker' ? "the maker's manager" : `manager of ${gate[key]}`) : String(gate[key]);
    const count = need === '1' ? '' : need === 'all' ? ' · all' : / %$|%$/.test(need) ? ` · ${need}` : ` · ${need} needed`;
    return [`${label} · ${value}${count}`];
  }
  return [];
}

// ---- Edits: each returns new tables; the server compiles them. ----

/** A new review step after `after`, taking over its forward moves; the old step now moves on to it. */
export function insertStep(tables: Tables, after: string, lines: Line[]): Tables {
  const name = uniqueName(tables, 'New step');
  const steps = [...tables.steps];
  steps.splice(steps.findIndex(step => step.step_name === after) + 1, 0, { step_name: name, kind: 'Review' });
  const forwardActions = new Set(lines.filter(line => line.from === after && (line.decision === 'approve' || line.decision === 'move')).map(line => line.action));
  const moves = tables.moves.map(move => move.from_steps.includes(after) && move.from_steps.length === 1 && forwardActions.has(move.action)
    ? { ...move, from_steps: [name] } : move);
  const label = steps.find(step => step.step_name === after)?.kind === 'Draft' ? 'Submit' : 'Approve';
  moves.push({ from_steps: [after], to_step: name, action: label });
  return { ...tables, steps, moves };
}

/** Removes a step, its approvers and the moves that only start from it; moves into it go where it went. */
export function deleteStep(tables: Tables, name: string): Tables {
  const onward = tables.moves.find(move => move.from_steps.length === 1 && move.from_steps[0] === name)?.to_step;
  const moves = tables.moves
    .map(move => ({ ...move, from_steps: move.from_steps.filter(from => from !== name) }))
    .filter(move => move.from_steps.length > 0)
    .flatMap(move => move.to_step !== name ? [move] : onward ? [{ ...move, to_step: onward }] : []);
  return { steps: tables.steps.filter(step => step.step_name !== name), approvers: tables.approvers.filter(row => row.step !== name), moves };
}

/** Renames a step everywhere it is named. */
export function renameStep(tables: Tables, from: string, to: string): Tables {
  if (!to.trim() || from === to) return tables;
  return {
    steps: tables.steps.map(step => step.step_name === from ? { ...step, step_name: to } : step),
    approvers: tables.approvers.map(row => row.step === from ? { ...row, step: to } : row),
    moves: tables.moves.map(move => ({ ...move, from_steps: move.from_steps.map(name => name === from ? to : name),
      to_step: move.to_step === from ? to : move.to_step }))
  };
}

export function uniqueName(tables: Tables, base: string): string {
  const taken = new Set(tables.steps.map(step => step.step_name));
  if (!taken.has(base)) return base;
  let n = 2;
  while (taken.has(`${base} ${n}`)) n++;
  return `${base} ${n}`;
}

/** Only the values the tables hold, without the saved rows' bookkeeping. */
export function cleanRows<T extends Record<string, unknown>>(rows: unknown, keep: readonly string[]): T[] {
  return (Array.isArray(rows) ? rows : []).map(row => Object.fromEntries(keep.filter(key => (row as Record<string, unknown>)[key] !== undefined
    && (row as Record<string, unknown>)[key] !== null).map(key => [key, (row as Record<string, unknown>)[key]])) as T);
}

export const STEP_KEYS = ['step_name', 'kind', 'combine', 'due', 'editable_fields', 'help', 'remind_before', 'escalate_to', 'overdue_action'] as const;
export const APPROVER_KEYS = ['step', 'who', 'person', 'how_many', 'count_rejections'] as const;
export const MOVE_KEYS = ['from_steps', 'to_step', 'action', 'needs_reason', 'only_maker', 'when_field', 'when_operator', 'when_value', 'after', 'help'] as const;
