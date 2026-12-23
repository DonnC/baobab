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
