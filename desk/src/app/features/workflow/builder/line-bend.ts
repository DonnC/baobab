/**
 * Bending a builder line by dragging any part of it. The line is drawn from its start through its bend points to its
 * end, all in canvas coordinates; a drag near a bend point moves it, anywhere else adds one where the drag began.
 */
export interface Point { x: number; y: number }

/** A pointer position in canvas coordinates, through the canvas's pan and zoom (origin at its top left). */
export function toCanvas(flow: Element, canvas: Element, clientX: number, clientY: number): Point {
  const box = flow.getBoundingClientRect();
  const transform = getComputedStyle(canvas).transform;
  const matrix = transform && transform !== 'none' ? new DOMMatrixReadOnly(transform) : new DOMMatrixReadOnly();
  return { x: (clientX - box.left - matrix.e) / (matrix.a || 1), y: (clientY - box.top - matrix.f) / (matrix.d || 1) };
}

/** The canvas zoom, for distances that should stay the same size on screen. */
export function zoomOf(canvas: Element): number {
  const transform = getComputedStyle(canvas).transform;
  return transform && transform !== 'none' ? new DOMMatrixReadOnly(transform).a || 1 : 1;
}

/** The bend point within `reach` of `at`, or -1. */
export function nearBend(bends: readonly Point[], at: Point, reach: number): number {
  let best = -1, distance = reach;
  bends.forEach((point, index) => {
    const away = Math.hypot(point.x - at.x, point.y - at.y);
    if (away <= distance) { best = index; distance = away; }
  });
  return best;
}

/** Where a new bend point at `at` goes among the existing ones: on the stretch of the line it is closest to. */
export function bendIndex(start: Point, bends: readonly Point[], end: Point, at: Point): number {
  const line = [start, ...bends, end];
  let best = 0, distance = Infinity;
  for (let i = 0; i < line.length - 1; i++) {
    const away = toSegment(at, line[i], line[i + 1]);
    if (away < distance) { best = i; distance = away; }
  }
  return best;
}

function toSegment(p: Point, a: Point, b: Point): number {
  const dx = b.x - a.x, dy = b.y - a.y;
  const length = dx * dx + dy * dy;
  const t = length ? Math.max(0, Math.min(1, ((p.x - a.x) * dx + (p.y - a.y) * dy) / length)) : 0;
  return Math.hypot(p.x - (a.x + t * dx), p.y - (a.y + t * dy));
}

/** A hint drawn on a hovered line: the middle of a straight run, or a corner where the line turns. */
export interface Handle { x: number; y: number; corner: boolean }

/**
 * Handles for a line sampled along its length: one in the middle of each straight run longer than `minRun`, and one at
 * each turn between runs. Builder lines are made of horizontal and vertical runs joined by short rounded corners.
 */
export function handlesOf(samples: readonly Point[], minRun = 24): Handle[] {
  const runs: { from: Point; to: Point; across: boolean }[] = [];
  for (let i = 1; i < samples.length; i++) {
    const a = samples[i - 1], b = samples[i];
    const dx = Math.abs(b.x - a.x), dy = Math.abs(b.y - a.y);
    if (dx < 0.5 && dy < 0.5) continue;
    const across = dx >= dy;
    const last = runs.at(-1);
    if (last && last.across === across) last.to = b;
    else runs.push({ from: a, to: b, across });
  }
  const straight = runs.filter(run => Math.hypot(run.to.x - run.from.x, run.to.y - run.from.y) >= minRun);
  const handles: Handle[] = [];
  straight.forEach((run, index) => {
    handles.push({ x: (run.from.x + run.to.x) / 2, y: (run.from.y + run.to.y) / 2, corner: false });
    const next = straight[index + 1];
    if (next) handles.push({ x: (run.to.x + next.from.x) / 2, y: (run.to.y + next.from.y) / 2, corner: true });
  });
  return handles;
}
