import { DocumentDefinition, DocumentField, FieldType } from 'vant-flow';

import { BaobabFieldDefinition, BaobabResourceDefinition } from '../../data-access/models/baobab-api.models';

const toFieldType = (field: BaobabFieldDefinition): FieldType => {
  switch (field.fieldtype.toLowerCase()) {
    case 'select':
      return 'Select';
    case 'int':
      return 'Int';
    case 'float':
      return 'Float';
    case 'currency':
      return 'Currency';
    case 'percent':
      return 'Percent';
    case 'duration':
      return 'Duration';
    case 'date':
      return 'Date';
    case 'datetime':
      return 'Datetime';
    case 'link':
      return 'Link';
    case 'table':
      return 'Table';
    case 'boolean':
    case 'check':
      return 'Check';
    case 'text':
      return 'Text';
    default:
      return 'Data';
  }
};

const toField = (field: BaobabFieldDefinition): DocumentField =>
  ({
    id: field.field_id,
    fieldname: field.fieldname,
    fieldtype: toFieldType(field),
    label: field.label,
    mandatory: field.required,
    default: field.default_value,
    indexed: field.indexed,
    options: field.options ?? undefined,
    ...(field.in_list_view !== undefined ? { in_list_view: field.in_list_view } : {})
  }) as DocumentField;

export const buildDocumentDefinitionFromSchema = (
  schema: BaobabResourceDefinition
): DocumentDefinition => {
  const fields = schema.fields.map(toField);
  const midpoint = Math.max(1, Math.ceil(fields.length / 2));

  return {
    name: schema.resource_name,
    module: schema.module,
    description: schema.resource_label,
    sections: [
      {
        id: 'generated-section',
        label: schema.resource_label,
        description: '',
        columns_count: 2,
        columns: [
          { id: 'generated-left', fields: fields.slice(0, midpoint) },
          { id: 'generated-right', fields: fields.slice(midpoint) }
        ]
      }
    ],
    actions: {
      submit: {
        label: 'Save Record',
        visible: true,
        type: 'primary'
      }
    }
  };
};
