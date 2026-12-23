import { bendIndex, handlesOf, nearBend } from './line-bend';

describe('line bending', () => {
  it('adds a bend on the stretch of the line nearest the drag', () => {
    const start = { x: 0, y: 0 }, end = { x: 200, y: 0 };
    expect(bendIndex(start, [], end, { x: 50, y: 10 })).toBe(0);
    const bends = [{ x: 100, y: 100 }];
    expect(bendIndex(start, bends, end, { x: 40, y: 40 })).toBe(0);
    expect(bendIndex(start, bends, end, { x: 160, y: 40 })).toBe(1);
  });

  it('moves an existing bend when the drag starts on it', () => {
    const bends = [{ x: 100, y: 100 }, { x: 150, y: 20 }];
    expect(nearBend(bends, { x: 104, y: 97 }, 12)).toBe(0);
    expect(nearBend(bends, { x: 60, y: 60 }, 12)).toBe(-1);
  });
});

import { typed } from './workflow-builder.component';

describe('Try it values', () => {
  it('keep their field type', () => {
    expect(typed('currency', '75000')).toBe(75000);
    expect(typed('data', '007')).toBe('007');
    expect(typed('check', 'yes')).toBe(1);
  });
});

describe('handlesOf', () => {
  it('marks the middle of each straight run and each turn', () => {
    const samples = [] as { x: number; y: number }[];
    for (let x = 0; x <= 100; x += 5) samples.push({ x, y: 0 });
    for (let y = 5; y <= 60; y += 5) samples.push({ x: 100, y });
    const handles = handlesOf(samples);
    expect(handles).toEqual([
      { x: 50, y: 0, corner: false },
      { x: 100, y: 0, corner: true },
      { x: 100, y: 30, corner: false }
    ]);
  });
});
