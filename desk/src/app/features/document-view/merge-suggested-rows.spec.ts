import { mergeSuggestedRows } from './document-view.component';

describe('mergeSuggestedRows', () => {
  it('keeps cells a suggested row does not mention, by row id', () => {
    const current = { sub_task_items: [{ id: 'r1', title: 'One', status: 'Todo', notes: 'kept' }] } as Record<string, unknown>;
    const merged = mergeSuggestedRows({ sub_task_items: [{ id: 'r1', status: 'Done' }, { title: 'New' }], subject: 'S' },
      field => current[field]);
    expect(merged['sub_task_items']).toEqual([{ id: 'r1', title: 'One', status: 'Done', notes: 'kept' }, { title: 'New' }]);
    expect(merged['subject']).toBe('S');
  });
});
