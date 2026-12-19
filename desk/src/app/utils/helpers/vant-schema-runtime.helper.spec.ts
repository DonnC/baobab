import { DocumentDefinition } from 'vant-flow';
import { extractBaobabContract } from './schema-flattener';
import { applyBaobabRuntimeHints } from './vant-schema-runtime.helper';

describe('Link columns in tables', () => {
  const table = (tableFields?: unknown[]): DocumentDefinition => ({ name: 'Task', module: 'app', version: '1', sections: [{ id: 's', label: '', columns: [{ id: 'c', fields: [
              { id: 'items', fieldname: 'items', label: 'Items', fieldtype: 'ChildTable', options: 'SubTaskItem', table_fields: tableFields } as never
            ] }] }] });
  const columns = (schema: DocumentDefinition) => schema.sections[0].columns[0].fields[0].table_fields as unknown as Array<Record<string, any>>;

  it('search when the form lists its own columns, keeping their settings', () => {
    const schema = table([{ id: 'a', fieldname: 'assigned_to', label: 'Assigned to', fieldtype: 'Link', options: 'User', link_config: { filters: { enabled: 'true' } } },
      { id: 't', fieldname: 'title', label: 'Title', fieldtype: 'Data' }]);
    const [assigned, title] = columns(applyBaobabRuntimeHints(schema));
    expect(assigned['link_config'].data_source).toBe('baobab://document/User');
    expect(assigned['link_config'].filters).toEqual({ enabled: 'true' });
    expect(title['link_config']).toBeUndefined();
    expect(columns(schema)[0]['link_config'].data_source).toBeUndefined();
  });

  it('search when the columns come from the child document', () => {
    const child = { fields: [{ field_id: 'a', fieldname: 'assigned_to', label: 'Assigned to', fieldtype: 'Link', options: 'User', required: false }] };
    const [assigned] = columns(applyBaobabRuntimeHints(table(), new Map([['SubTaskItem', child as never]])));
    expect(assigned['link_config'].data_source).toBe('baobab://document/User');
  });
});

describe('Fields that fill from a link', () => {
  const schema = { name: 'Timesheet', module: 'app', version: '1', sections: [{ id: 's', label: '', columns: [{ id: 'c', fields: [
              { id: 't', fieldname: 'task', label: 'Task', fieldtype: 'Link', options: 'Task' },
              { id: 'p', fieldname: 'project', label: 'Project', fieldtype: 'Link', options: 'Project', fetch_from: 'task.project' }
            ] }] }] } as DocumentDefinition;

  it('get the whole linked record with the picked option', () => {
    const [task] = applyBaobabRuntimeHints(schema).sections[0].columns[0].fields;
    expect(task.link_config?.mapping).toEqual(expect.objectContaining({ record: 'record' }));
  });

  it('keep their source in the contract the server checks', () => {
    expect(extractBaobabContract(schema).fields.find(field => field.fieldname === 'project')?.fetch_from).toBe('task.project');
  });
});

describe('Polymorphic inspection links', () => {
  const schema: DocumentDefinition = { name: 'AuditEvent', module: 'core', version: '1', sections: [{ id: 'record', label: 'Record', columns: [{ id: 'record-column', fields: [{ id: 'reference', fieldname: 'reference_id', label: 'Record', fieldtype: 'Link', options: 'field:reference_type', read_only: true }] }] }] };
  it('resolves a native Link using the current record without altering the stored schema or ID', () => {
    const record = { reference_type: 'Project', reference_id: 'stable-id' };
    const result = applyBaobabRuntimeHints(schema, new Map(), record).sections[0].columns[0].fields[0];
    expect(result.fieldtype).toBe('Link');
    expect(result.options).toBe('Project');
    expect(result.link_config?.data_source).toBe('baobab://document/Project');
    expect(schema.sections[0].columns[0].fields[0].options).toBe('field:reference_type');
    expect(record.reference_id).toBe('stable-id');
  });
  it('preserves an unresolvable reference as data without a fabricated target', () => {
    const field = applyBaobabRuntimeHints(schema).sections[0].columns[0].fields[0];
    expect(field.fieldtype).toBe('Data');
    expect(field.link_config).toBeUndefined();
  });
});
