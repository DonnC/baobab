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

/**
 * For each Link field, the fields of its record that other fields on the same form copy (`customer.email` copies
 * `email` from the record in `customer`). A link search then asks only for those and the title fields, not whole records.
 */
export const fetchedThroughLinks = (fields: Array<{ fetch_from?: string | null }>): Map<string, string[]> => {
  const needs = new Map<string, Set<string>>();
  for (const field of fields) {
    const [link, first] = String(field.fetch_from ?? '').trim().split('.');
    if (!link || !first) continue;
    if (!needs.has(link)) needs.set(link, new Set());
    needs.get(link)!.add(first);
  }
  return new Map([...needs].map(([link, wanted]) => [link, [...wanted]]));
};

/** Where Desk notes on a Link field which fields its record must bring (see {@link fetchedThroughLinks}). */
export const FETCH_FIELDS = 'baobab_fetch_fields';

const withFetchFields = <T extends { fieldname?: string; link_config?: unknown }>(field: T, needs: Map<string, string[]>): T => {
  const wanted = field.fieldname ? needs.get(field.fieldname) : undefined;
  if (!wanted?.length || !field.link_config) return field;
  return { ...field, link_config: { ...(field.link_config as object), [FETCH_FIELDS]: wanted } };
};

const cloneField = (
  field: DocumentField,
  childSchemas: ReadonlyMap<string, BaobabResourceDefinition | null>,
  record: Record<string, unknown>,
  needs: Map<string, string[]> = new Map()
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
    const rowNeeds = fetchedThroughLinks(cloned.table_fields as Array<{ fetch_from?: string | null }>);
    cloned.table_fields = cloned.table_fields.map(withLinkSearch).map(column => withFetchFields(column, rowNeeds));
  }

  return withFetchFields(cloned, needs);
};

const cloneColumns = (
  columns: { id: string; fields: DocumentField[] }[],
  childSchemas: ReadonlyMap<string, BaobabResourceDefinition | null>,
  record: Record<string, unknown>,
  needs: Map<string, string[]> = new Map()
) =>
  columns.map(column => ({
    ...column,
    fields: column.fields.map(field => cloneField(field, childSchemas, record, needs))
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
): DocumentDefinition => {
  const needs = fetchedThroughLinks(collectDocumentFields(schema));
  return {
    ...structuredClone(schema),
    sections: schema.sections.map(section => ({
      ...section,
      columns: cloneColumns(section.columns, childSchemas, record, needs)
    })),
    steps: schema.steps?.map(step => ({
      ...step,
      sections: step.sections.map(section => ({
        ...section,
        columns: cloneColumns(section.columns, childSchemas, record, needs)
      }))
    }))
  };
};

export const updateSchemaDocumentMetadata = (
  schema: DocumentDefinition,
  patch: Partial<Record<'autoname' | 'track_changes' | 'track_views' | 'is_child_table' | 'readonly_after_save' | 'user_cannot_create' | 'single' | 'tree' | 'submittable', unknown>>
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
