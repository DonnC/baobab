import { recordTitle } from './record-title.pipe';

describe('recordTitle', () => {
  const contract = { autoname: 'UUID', fields: [{ fieldname: 'workflow_name', label: 'Name', fieldtype: 'Data' }] };

  it('shows the name field instead of a random id', () => {
    expect(recordTitle(contract, { name: 'f21197ef-5fdd', workflow_name: 'Project Sign-off' })).toBe('Project Sign-off');
  });

  it('falls back to the id when nothing names the record', () => {
    expect(recordTitle(contract, { name: 'f21197ef-5fdd', workflow_name: '' })).toBe('f21197ef-5fdd');
    expect(recordTitle({ autoname: 'field:code', fields: [] }, { name: 'x', code: 'LN-1' })).toBe('LN-1');
  });
});
