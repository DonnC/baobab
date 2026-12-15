import { DocumentDefinition } from 'vant-flow';
import { extractBaobabContract } from './schema-flattener';
import { updateSchemaDocumentMetadata } from './vant-schema-runtime.helper';

describe('Single documents in the contract', () => {
  const schema = { name: 'ShopSettings', module: 'task', version: '1', sections: [] } as DocumentDefinition;

  it('is off unless the schema metadata says single', () => {
    expect(extractBaobabContract(schema).single).toBe(false);
  });

  it('follows the Single switch in the document settings', () => {
    const single = updateSchemaDocumentMetadata(schema, { single: true });
    expect(extractBaobabContract(single).single).toBe(true);
    expect(extractBaobabContract(updateSchemaDocumentMetadata(single, { single: false })).single).toBe(false);
  });
});
