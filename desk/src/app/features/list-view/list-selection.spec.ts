import { ListSelection } from './list-selection';

describe('ListSelection', () => {
  it('ticks rows, ticks or clears the whole page, and clears', () => {
    const selection = new ListSelection();
    selection.toggle('A');
    selection.toggle('B');
    expect(selection.names()).toEqual(['A', 'B']);
    selection.toggle('A');
    expect(selection.names()).toEqual(['B']);
    selection.toggleAll(['A', 'B', 'C']);
    expect(selection.count()).toBe(3);
    expect(selection.allOf(['A', 'B', 'C'])).toBe(true);
    selection.toggleAll(['A', 'B', 'C']);
    expect(selection.count()).toBe(0);
    selection.toggle('C');
    selection.clear();
    expect(selection.names()).toEqual([]);
  });
});
