import { DocumentDefinition, DocumentField, FieldType, TableColumnDef } from 'vant-flow';

import { BaobabFieldDefinition, BaobabResourceDefinition } from '../../data-access/models/baobab-api.models';

const DEFAULT_LINK_MAPPING = {
  id: 'id',
  title: 'title',
  description: 'description',
  record: 'record'
};

const INTERNAL_CHILD_FIELDS = new Set(['parent', 'parenttype', 'parentfield', 'idx']);

const toFieldType = (field: BaobabFieldDefinition): FieldType => {
  switch (field.fieldtype.toLowerCase()) {
    case 'select':
      return 'Select';
    case 'int':
      return 'Int';
    case 'float':
    case 'currency':
      return 'Float';
    case 'date':
      return 'Date';
    case 'datetime':
      return 'Datetime';
    case 'link':
      return 'Link';
    case 'table':
      return 'Table';
    case 'check':
    case 'boolean':
      return 'Check';
    case 'text':
      return 'Text';
    case 'signature':
      return 'Signature';
    case 'attach':
    case 'file':
      return 'Attach';
    default:
      return 'Data';
  }
};

const toTableField = (field: BaobabFieldDefinition): TableColumnDef => ({
  id: field.field_id,
  fieldname: field.fieldname,
  fieldtype: toFieldType(field),
  label: field.label,
  mandatory: field.required,
  default: field.default_value,
  indexed: field.indexed,
  in_list_view: field.in_list_view,
  options: field.options ?? undefined,
  fetch_from: field.fetch_from ?? undefined,
  unique: field.unique,
  no_copy: field.no_copy
}) as TableColumnDef;

const buildLinkConfig = (targetDocument: string, existing?: DocumentField['link_config']) => ({
  method: 'GET' as const,
  cache: true,
  min_query_length: 0,
  page_size: 20,
  search_param: 'q',
  limit_param: 'limit',
  ...existing,
  data_source: `baobab://document/${targetDocument}`,
  mapping: {
    ...DEFAULT_LINK_MAPPING,
    ...(existing?.mapping ?? {})
  }
});

const normalizeLookupConfig = (existing?: DocumentField['link_config']) => {
  if (!existing?.data_source) {
    return existing;
  }

  return {
    method: 'GET' as const,
    cache: true,
    min_query_length: 0,
    page_size: 20,
    search_param: 'q',
    limit_param: 'limit',
    ...existing,
    mapping: {
      ...DEFAULT_LINK_MAPPING,
      ...(existing.mapping ?? {})
    }
  };
};

/** Baobab inspection links can resolve their document target from a sibling field, without evaluation. */
export const DYNAMIC_LINK_PREFIX = 'field:';
export const isDynamicLink = (options?: string | null): boolean => Boolean(options?.startsWith(DYNAMIC_LINK_PREFIX));

/** A table's Link column searches like a Link field does: the grid only asks for options when the column names a source. */
const withLinkSearch = (column: TableColumnDef): TableColumnDef => {
  const target = column.fieldtype === 'Link' && typeof column.options === 'string' ? column.options.trim() : '';
  return target && !isDynamicLink(target)
    ? { ...column, link_config: buildLinkConfig(target, (column as DocumentField).link_config) } as TableColumnDef
    : column;
};

const cloneField = (
  field: DocumentField,
  childSchemas: ReadonlyMap<string, BaobabResourceDefinition | null>,
  record: Record<string, unknown>
): DocumentField => {
  const cloned = structuredClone(field);
  if (cloned.fieldtype === 'Link' && isDynamicLink(cloned.options)) {
    const target = record[cloned.options!.slice(DYNAMIC_LINK_PREFIX.length)];
    cloned.options = typeof target === 'string' ? target.trim() : '';
    if (!cloned.options) {cloned.fieldtype = 'Data'; delete cloned.link_config;}
  }
  const targetDocument = typeof cloned.options === 'string' ? cloned.options.trim() : '';

  if (cloned.fieldtype === 'Link' && targetDocument) {
    cloned.link_config = buildLinkConfig(targetDocument, cloned.link_config);
  }

  if (cloned.fieldtype === 'Url') {
    cloned.link_config = normalizeLookupConfig(cloned.link_config);
  }

  if (cloned.fieldtype === 'ChildTable' && targetDocument && (!cloned.table_fields || cloned.table_fields.length === 0)) {
    const childSchema = childSchemas.get(targetDocument);
    if (childSchema) {
      cloned.table_fields = childSchema.fields
        .filter(childField => !INTERNAL_CHILD_FIELDS.has(childField.fieldname))
        .map(toTableField);
    }
  }

  if (cloned.table_fields?.length) {
    cloned.table_fields = cloned.table_fields.map(withLinkSearch);
  }

  return cloned;
};

const cloneColumns = (
  columns: { id: string; fields: DocumentField[] }[],
  childSchemas: ReadonlyMap<string, BaobabResourceDefinition | null>,
  record: Record<string, unknown>
) =>
  columns.map(column => ({
    ...column,
    fields: column.fields.map(field => cloneField(field, childSchemas, record))
  }));

const collectDocumentFields = (document: DocumentDefinition): DocumentField[] => {
  const sectionFields = (document.sections ?? []).flatMap(section =>
    (section.columns ?? []).flatMap(column => column.fields ?? [])
  );
  const stepFields = (document.steps ?? []).flatMap(step =>
    (step.sections ?? []).flatMap(section =>
      (section.columns ?? []).flatMap(column => column.fields ?? [])
    )
  );
  return [...sectionFields, ...stepFields];
};

export const collectChildRuntimeTargets = (document: DocumentDefinition): string[] =>
  Array.from(
    new Set(
      collectDocumentFields(document)
        .filter(field => String(field.fieldtype) === 'ChildTable' && typeof field.options === 'string' && field.options.trim())
        .map(field => field.options!.trim())
    )
  );

export const applyBaobabRuntimeHints = (
  schema: DocumentDefinition,
  childSchemas: ReadonlyMap<string, BaobabResourceDefinition | null> = new Map(),
  record: Record<string, unknown> = {}
): DocumentDefinition => ({
  ...structuredClone(schema),
  sections: schema.sections.map(section => ({
    ...section,
    columns: cloneColumns(section.columns, childSchemas, record)
  })),
  steps: schema.steps?.map(step => ({
    ...step,
    sections: step.sections.map(section => ({
      ...section,
      columns: cloneColumns(section.columns, childSchemas, record)
    }))
  }))
});

export const updateSchemaDocumentMetadata = (
  schema: DocumentDefinition,
  patch: Partial<Record<'autoname' | 'track_changes' | 'track_views' | 'is_child_table' | 'readonly_after_save' | 'user_cannot_create' | 'single' | 'tree', unknown>>
): DocumentDefinition => {
  const cloned = structuredClone(schema) as DocumentDefinition & Record<string, unknown> & {
    metadata?: Record<string, unknown>;
  };

  cloned.metadata = {
    ...(cloned.metadata ?? {}),
    ...patch
  };

  return {
    ...cloned,
    ...patch
  } as DocumentDefinition;
};
