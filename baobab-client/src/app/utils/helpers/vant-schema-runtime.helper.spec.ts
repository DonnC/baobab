import { DocumentDefinition } from 'vant-flow';
import { applyBaobabRuntimeHints } from './vant-schema-runtime.helper';

describe('Polymorphic inspection links', () => {
  const schema: DocumentDefinition = {name:'AuditEvent',module:'core',version:'1',sections:[{id:'record',label:'Record',columns:[{id:'record-column',fields:[{id:'reference',fieldname:'reference_id',label:'Record',fieldtype:'Link',options:'field:reference_type',read_only:true}]}]}]};
  it('resolves a native Link using the current record without altering the stored schema or ID', () => {
    const record={reference_type:'Project',reference_id:'stable-id'};
    const result=applyBaobabRuntimeHints(schema,new Map(),record).sections[0].columns[0].fields[0];
    expect(result.fieldtype).toBe('Link');expect(result.options).toBe('Project');
    expect(result.link_config?.data_source).toBe('baobab://document/Project');
    expect(schema.sections[0].columns[0].fields[0].options).toBe('field:reference_type');
    expect(record.reference_id).toBe('stable-id');
  });
  it('preserves an unresolvable reference as data without a fabricated target', () => {
    const field=applyBaobabRuntimeHints(schema).sections[0].columns[0].fields[0];
    expect(field.fieldtype).toBe('Data');expect(field.link_config).toBeUndefined();
  });
});
