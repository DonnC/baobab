import { mergeSuggestedRows } from './document-view.component';

describe('mergeSuggestedRows', () => {
  it('keeps cells a suggested row does not mention, by row id', () => {
    const current = { sub_task_items: [{ id: 'r1', title: 'One', status: 'Todo', notes: 'kept' }] } as Record<string, unknown>;
    const merged = mergeSuggestedRows({ sub_task_items: [{ id: 'r1', status: 'Done' }, { title: 'New' }], subject: 'S' },
      field => current[field]);
    expect(merged['sub_task_items']).toEqual([{ id: 'r1', title: 'One', status: 'Done', notes: 'kept' }, { title: 'New' }]);
    expect(merged['subject']).toBe('S');
  });

  it('matches rows by row name and never drops rows the suggestion leaves out', () => {
    const current = { sub_task_items: [
      { id: 'r1', name: 'r1', title: 'One', notes: 'hidden from the assistant' },
      { id: 'r2', name: 'r2', title: 'Two', notes: 'also hidden' },
    ] } as Record<string, unknown>;
    const merged = mergeSuggestedRows({ sub_task_items: [{ name: 'r1', title: 'Renamed' }, { title: 'Added' }] }, field => current[field]);
    expect(merged['sub_task_items']).toEqual([
      { id: 'r1', name: 'r1', title: 'Renamed', notes: 'hidden from the assistant' },
      { title: 'Added' },
      { id: 'r2', name: 'r2', title: 'Two', notes: 'also hidden' },
    ]);
  });
});
