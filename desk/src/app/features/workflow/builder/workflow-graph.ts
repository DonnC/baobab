/**
 * The visual builder's model. It draws a workflow from its JSON definition, the one shape every way of editing ends in
 * (the guided tables, the JSON editor, an app's file, the assistant), and edits only the guided tables' rows, which
 * the server compiles to that JSON. Nothing here decides what a move means: the server sends each move's decision.
 */

export interface StepRow { step_name: string; kind: string; outcome?: string; combine?: string; due?: string; editable_fields?: string[] | string;
  help?: string; remind_before?: string; escalate_to?: string; escalate_person?: string; overdue_action?: string; [key: string]: unknown; }
export interface ApproverRow { step: string; who?: string; person?: string; how_many?: string; count_rejections?: boolean | number; [key: string]: unknown; }
export interface MoveRow { from_steps: string[]; to_step: string; action: string; needs_reason?: boolean | number; only_maker?: boolean | number;
  when_field?: string; when_operator?: string; when_value?: string; after?: string; help?: string; [key: string]: unknown; }
export interface Tables { steps: StepRow[]; approvers: ApproverRow[]; moves: MoveRow[]; }

export type Decision = 'approve' | 'reject' | 'return' | 'move';
export interface Line { from: string; action: string; to: string; decision: Decision; when: unknown[][]; reason: boolean; by: string | null; }
/** Allowed but probably a mistake; never blocks publishing. */
export interface Warning { step: string | null; message: string; }
/** The server's plain sentences for one step and each of its buttons. */
export interface StepWords { name: string; kind: string; says: string; moves: { action: string; to: string; decision: Decision; says: string }[]; }
export interface Compiled { definition: WorkflowJson | null; lines: Line[]; problems: string[]; warnings?: Warning[]; words?: StepWords[]; }

export interface StateJson { name: string; kind: string; due?: string; approvers?: Record<string, unknown>; outcome?: string;
  remind_before?: string; on_overdue?: { action?: string }; }
export interface WorkflowJson { workflow?: string; document?: string; states?: StateJson[]; }

export interface Badge { action: string; to: string; decision: Decision; }
export interface GraphNode {
  id: string; name: string; kind: string; x: number; y: number;
  /** Who decides, one short line each: "Role · Credit Committee 2", "the maker's manager". */
  who: string[];
  due: string | null; timed: string | null; outcome: string | null;
  /** Unused since every button became a line; kept empty for callers. */
  badges: Badge[];
  remind: string | null;
  problems: string[];
  warnings: string[];
}
/** forward runs down the page; back loops round the side (returns, resubmits); reject drops to a rejected end. */
export type EdgeKind = 'forward' | 'back' | 'reject';
export interface GraphEdge { id: string; from: string; to: string; action: string; when: string | null; kind: EdgeKind;
  /** Connector ids at each end: which side of the card the line leaves and arrives. */
  source: string; target: string;
  /** The step names and button the line stands for, to find its row in the Moves table. */
  fromStep: string; toStep: string;
  /** Bends someone dragged into the line; empty for a straight route. */
  waypoints: { x: number; y: number }[]; }
export type Positions = Record<string, { x: number; y: number }>;
/** Per button (lineKey), where its line bends and which side of each card it uses when someone chose it. */
export type Bends = Record<string, { points?: { x: number; y: number }[]; source?: string; target?: string }>;
export const lineKey = (from: string, action: string, to: string) => `${from}|${action}|${to}`;
/** The side part of a connector id: "s3-left" gives "left". */
export const sideOf = (connectorId: string) => connectorId.slice(connectorId.indexOf('-') + 1);
export interface Graph { nodes: GraphNode[]; edges: GraphEdge[]; width: number; height: number; }

export const CARD_WIDTH = 260;
const COLUMN = 300;
const ROW = 200;

/** Lays a workflow out top-down from its first step: forward moves are lines, everything else is a badge. */
export function layout(definition: WorkflowJson | null, lines: Line[], problems: string[], saved: Positions = {}, bends: Bends = {},
  warnings: Warning[] = []): Graph {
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

  // Corrections sit left of and half a row below the first step that sends work to them: the return drops into the
  // card and the way back runs up the outside into that step's side, so the two lines never cross.
  const nextLeft = new Map<number, number>();
  for (const state of states.filter(entry => entry.kind === 'corrections')) {
    const sender = lines.find(line => line.to === state.name && position.has(line.from) && kind(line.from) !== 'corrections');
    const row = sender ? position.get(sender.from)!.y : 0;
    const rowLeft = Math.min(centre, ...[...position.entries()]
      .filter(([name, place]) => place.y === row && kind(name) !== 'corrections').map(([, place]) => place.x));
    const x = (nextLeft.get(row) ?? rowLeft) - COLUMN;
    nextLeft.set(row, x);
    position.set(state.name, { x, y: row + ROW / 2 });
  }
  const leftmost = Math.min(...[...position.values()].map(place => place.x));
  if (leftmost < 0) for (const place of position.values()) place.x -= leftmost;

  const id = (name: string) => `s${states.findIndex(state => state.name === name)}`;
  const at = (name: string) => saved[name] ?? position.get(name) ?? { x: 0, y: 0 };
  const box = (name: string) => ({ name, ...at(name), w: CARD_WIDTH, h: cardHeight(byName.get(name)!) });
  const boxes = states.map(state => box(state.name));
  const lanes = new Lanes(boxes);
  const middle = (Math.min(...boxes.map(entry => entry.x)) + Math.max(...boxes.map(entry => entry.x + entry.w))) / 2;
  const drawn = lines.filter(line => byName.has(line.from) && byName.has(line.to));
  // Shorter lines take the lanes nearest the cards, so lines into the same place nest rather than cross.
  const order = drawn.map((line, i) => i).sort((a, b) => Math.abs(at(drawn[a].to).y - at(drawn[a].from).y) - Math.abs(at(drawn[b].to).y - at(drawn[b].from).y));
  const arriving = new Map<string, number>();
  const routes = new Map<number, { source: string; target: string; waypoints: { x: number; y: number }[] }>();
  for (const i of order) {
    const line = drawn[i];
    if (bends[lineKey(line.from, line.action, line.to)]) continue;
    const from = box(line.from), to = box(line.to);
    // A step beside it in the same row is joined side to side, as before.
    if (Math.abs(to.y - from.y) < 20) continue;
    const goingUp = to.y < from.y;
    if (!goingUp && !lanes.blocked(from, to)) continue;
    // Round the side nearer the step it goes to, in its own lane clear of every card it passes. A way back out of
    // corrections keeps to that card's outer side, so it doesn't run across the diagram.
    const leftward = kind(line.from) === 'corrections' ? from.x + from.w / 2 < middle : to.x + to.w / 2 < from.x + from.w / 2 - 40;
    const lane = lanes.take(leftward ? 'left' : 'right', Math.min(from.y, to.y), Math.max(from.y + from.h, to.y + to.h));
    const fromId = id(line.from), toId = id(line.to);
    const leave = { x: lane, y: from.y + from.h * 0.62 };
    if (goingUp) {
      routes.set(i, { source: `${fromId}-${leftward ? 'lout' : 'rout'}`, target: `${toId}-${leftward ? 'left' : 'right'}`,
        waypoints: [leave, { x: lane, y: to.y + to.h * 0.38 }] });
    } else {
      // Lines into the same card turn in at different heights, so their last stretches don't overlap.
      const into = arriving.get(line.to) ?? 0;
      arriving.set(line.to, into + 1);
      const above = to.y - 22 - into * 12;
      routes.set(i, { source: `${fromId}-${leftward ? 'lout' : 'rout'}`, target: `${toId}-in`,
        waypoints: [leave, { x: lane, y: above }, { x: to.x + to.w / 2, y: above }] });
    }
  }
  // Every button is a line, so the diagram alone shows where each one leads.
  const edges: GraphEdge[] = drawn.map((line, i) => {
    const rejects = line.decision === 'reject' || byName.get(line.to)?.outcome === 'rejected';
    const down = forward(line, kind) && (depth.get(line.to) ?? -1) > (depth.get(line.from) ?? 0) && kind(line.to) !== 'corrections';
    const edgeKind: EdgeKind = rejects ? 'reject' : down ? 'forward' : 'back';
    const from = id(line.from), to = id(line.to);
    const bend = bends[lineKey(line.from, line.action, line.to)];
    const route = routes.get(i);
    const dx = at(line.to).x - at(line.from).x;
    const [source, target] = route ? [route.source, route.target] : edgeKind !== 'back' ? [`${from}-out`, `${to}-in`]
      : dx < -40 ? [`${from}-lout`, `${to}-right`] : dx > 40 ? [`${from}-rout`, `${to}-left`] : [`${from}-rout`, `${to}-right`];
    return { id: `e${i}`, from, to, action: line.action, when: whenText(line.when), kind: edgeKind,
      source: bend?.source ? `${from}-${bend.source}` : source, target: bend?.target ? `${to}-${bend.target}` : target,
      fromStep: line.from, toStep: line.to, waypoints: bend?.points ?? route?.waypoints ?? [] };
  });

  const nodes = states.map(state => {
    const place = at(state.name);
    const own = problems.filter(problem => problem.includes(`"${state.name}"`) || problem.includes(` ${state.name}:`) || problem.startsWith(`${state.name}:`));
    return {
      id: id(state.name), name: state.name, kind: state.kind, x: place.x, y: place.y,
      who: state.approvers ? describeGate(state.approvers) : [],
      due: state.due ? plainTime(state.due) : null,
      remind: state.remind_before ? plainTime(state.remind_before) : null,
      timed: state.on_overdue?.action ? `if overdue, presses ${state.on_overdue.action}` : null,
      outcome: state.kind === 'final' ? (state.outcome ?? null) : null,
      badges: [],
      problems: own,
      warnings: warnings.filter(warning => warning.step === state.name).map(warning => warning.message)
    };
  });
  const width = Math.max(lanes.rightmost(), ...nodes.map(node => node.x + CARD_WIDTH));
  const height = Math.max(...nodes.map(node => node.y)) + ROW;
  return { nodes, edges, width, height };
}

/** About how tall a card draws: its title, one line per approver group, and its due and timer lines. */
export function cardHeight(state: StateJson): number {
  const who = state.approvers ? describeGate(state.approvers).length : 0;
  return 78 + who * 36 + (state.due ? 30 : 0) + (state.remind_before ? 24 : 0) + (state.on_overdue?.action ? 24 : 0);
}

interface Box { name: string; x: number; y: number; w: number; h: number; }

/**
 * Vertical lanes beside the cards for lines that would otherwise run through or behind one. Each lane sits clear of
 * every card in the rows it spans, and lines never share a lane where their spans overlap.
 */
export class Lanes {
  private static readonly GAP = 36;
  private static readonly STEP = 22;
  private readonly used: { side: 'left' | 'right'; x: number; top: number; bottom: number }[] = [];
  constructor(private readonly boxes: Box[]) {}

  /** Whether the straight run from one card's bottom to another's top would cross a third card. */
  blocked(from: Box, to: Box): boolean {
    const a = from.x + from.w / 2, b = to.x + to.w / 2;
    const left = Math.min(a, b) - 14, right = Math.max(a, b) + 14;
    const top = from.y + from.h, bottom = to.y;
    return this.boxes.some(other => other.name !== from.name && other.name !== to.name
      && other.x < right && other.x + other.w > left && other.y < bottom && other.y + other.h > top);
  }

  /** The x of a free lane on one side for the rows between top and bottom. */
  take(side: 'left' | 'right', top: number, bottom: number): number {
    const beside = this.boxes.filter(other => other.y < bottom && other.y + other.h > top);
    let x = side === 'right' ? Math.max(...beside.map(other => other.x + other.w)) + Lanes.GAP
      : Math.min(...beside.map(other => other.x)) - Lanes.GAP;
    const clashes = (at: number) => this.used.some(lane => lane.side === side && Math.abs(lane.x - at) < Lanes.STEP - 1
      && lane.top < bottom && lane.bottom > top);
    while (clashes(x)) x += side === 'right' ? Lanes.STEP : -Lanes.STEP;
    this.used.push({ side, x, top, bottom });
    return x;
  }

  rightmost(): number {
    return Math.max(0, ...this.used.filter(lane => lane.side === 'right').map(lane => lane.x + Lanes.GAP));
  }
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

/** What a step does, in one plain sentence for the side panel. */
/** "3d" as "3 days", the way the tables show times. */
export function plainTime(time: string): string {
  const parts = /^(\d+)([mhdw])$/.exec(time.trim());
  if (!parts) return time;
  const amount = Number(parts[1]);
  const unit = { m: 'minute', h: 'hour', d: 'day', w: 'week' }[parts[2] as 'm' | 'h' | 'd' | 'w'];
  return `${amount} ${unit}${amount === 1 ? '' : 's'}`;
}

export function summary(node: GraphNode): string {
  switch (node.kind) {
    case 'draft': return 'The person who starts the request fills it in, then presses one of the buttons below.';
    case 'corrections': return 'The request goes back to the person who started it, to correct and send again.';
    case 'final': return node.outcome === 'rejected' ? 'The request ends here, rejected.' : 'The request ends here, approved.';
    default: {
      const who = node.who.filter(line => !/must agree|any one group/.test(line));
      const decides = who.length ? `${who.join(who.length > 1 ? (node.who.includes('any one group') ? ' or ' : ' and ') : '')} decide${who.length > 1 ? '' : 's'}` : 'Nobody is chosen to decide yet';
      return `${decides}${node.due ? `, within ${node.due}` : ''}.`;
    }
  }
}

/** Removes the button a line stands for; a button shared by several steps keeps the others. */
export function deleteLine(tables: Tables, from: string, to: string, action: string): Tables {
  const moves = tables.moves.flatMap(move => {
    if (move.to_step !== to || move.action !== action || !move.from_steps.includes(from)) return [move];
    const rest = move.from_steps.filter(name => name !== from);
    return rest.length ? [{ ...move, from_steps: rest }] : [];
  });
  return { ...tables, moves };
}

/** A new button from one step to another, drawn by joining two cards. */
export function addLine(tables: Tables, from: string, to: string): Tables {
  if (from === to || tables.moves.some(move => move.from_steps.includes(from) && move.to_step === to)) return tables;
  const kind = tables.steps.find(step => step.step_name === from)?.kind;
  const target = tables.steps.find(step => step.step_name === to)?.kind;
  const action = kind === 'Draft' || kind === 'Corrections' ? 'Submit' : target === 'Corrections' ? 'Return for corrections'
    : /reject/i.test(to) ? 'Reject' : 'Approve';
  return { ...tables, moves: [...tables.moves, { from_steps: [from], to_step: to, action, ...(action === 'Reject' || action === 'Return for corrections' ? { needs_reason: 1 } : {}) }] };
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
/**
 * Removes a step. Lines into it are passed on to where it sends a request forward, when that is one step; a step
 * that only rejects, returns or splits leaves them for the person to reconnect, rather than guessing.
 */
export function deleteStep(tables: Tables, name: string): Tables {
  const kindOf = new Map(tables.steps.map(step => [step.step_name, step]));
  const forward = (target: string) => {
    const step = kindOf.get(target);
    if (!step || target === name) return false;
    const kind = (step.kind ?? '').toLowerCase();
    const outcome = (step.outcome ?? '').toLowerCase();
    return kind !== 'draft' && kind !== 'corrections' && !['rejected', 'cancelled', 'canceled'].includes(outcome);
  };
  const targets = new Set(tables.moves.filter(move => move.from_steps.length === 1 && move.from_steps[0] === name && forward(move.to_step))
    .map(move => move.to_step));
  const onward = targets.size === 1 ? [...targets][0] : undefined;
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

export const STEP_KEYS = ['step_name', 'kind', 'outcome', 'combine', 'due', 'editable_fields', 'help', 'remind_before', 'escalate_to', 'escalate_person', 'overdue_action'] as const;
export const APPROVER_KEYS = ['step', 'who', 'person', 'how_many', 'count_rejections', 'scope'] as const;
export const MOVE_KEYS = ['from_steps', 'to_step', 'action', 'needs_reason', 'only_maker', 'when_field', 'when_operator', 'when_value',
  'when_field_2', 'when_operator_2', 'when_value_2', 'when_field_3', 'when_operator_3', 'when_value_3', 'when_rule', 'check_rule', 'after', 'help'] as const;
