import { DocumentDefinition, extractBaobabDocumentContract } from 'vant-flow';

import {
  BaobabExtractedFieldContract,
  BaobabExtractedSchemaContract
} from '../../data-access/models/baobab-api.models';

const mapField = (field: Record<string, unknown>): BaobabExtractedFieldContract => ({
  field_id: String(field['field_id'] ?? ''),
  fieldname: String(field['fieldname'] ?? ''),
  label: String(field['label'] ?? ''),
  fieldtype: String(field['fieldtype'] ?? 'Data'),
  required: Boolean(field['required']),
  default_value: field['default_value'],
  indexed: Boolean(field['indexed']),
  in_list_view: Boolean(field['in_list_view']),
  unique: Boolean(field['unique']),
  virtual: Boolean(field['virtual']),
  options: typeof field['options'] === 'string' ? field['options'] : null
});

export const extractBaobabContract = (
  schema: DocumentDefinition
): BaobabExtractedSchemaContract => {
  const extracted = extractBaobabDocumentContract(schema) as unknown as Record<string, unknown>;

  return {
    document_type: String(extracted['document_type'] ?? schema.name),
    resource_label: String(extracted['resource_label'] ?? schema.name),
    module: String(extracted['module'] ?? schema.module ?? 'core'),
    table_name:
      typeof extracted['table_name'] === 'string' ? String(extracted['table_name']) : null,
    tenant_scoped: extracted['tenant_scoped'] !== false,
    autoname: typeof extracted['autoname'] === 'string' ? String(extracted['autoname']) : null,
    track_changes: Boolean(extracted['track_changes']),
    virtual_document: Boolean(extracted['virtual_document']),
    persistence_adapter:
      typeof extracted['persistence_adapter'] === 'string'
        ? String(extracted['persistence_adapter'])
        : null,
    is_child_doctype: Boolean(extracted['is_child_doctype']),
    fields: Array.isArray(extracted['fields'])
      ? extracted['fields'].map(field => mapField(field as Record<string, unknown>))
      : []
  };
};
