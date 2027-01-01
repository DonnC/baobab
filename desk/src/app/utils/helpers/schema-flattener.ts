import { DocumentDefinition } from 'vant-flow';

import {
  BaobabExtractedFieldContract,
  BaobabExtractedSchemaContract
} from '../../data-access/models/baobab-api.models';

type LooseField = Record<string, unknown>;
type LooseColumn = { fields?: LooseField[] };
type LooseSection = { columns?: LooseColumn[] };
type LooseStep = { sections?: LooseSection[] };
type LooseSchema = DocumentDefinition & Record<string, unknown>;

const UI_ONLY_FIELD_TYPES = new Set(['button']);
const LEGACY_FIELD_TYPE_MAP: Record<string, string> = {
  table: 'JSONTable'
};

const toBoolean = (value: unknown, fallback = false): boolean =>
  typeof value === 'boolean' ? value : fallback;

const toNullableString = (value: unknown): string | null =>
  typeof value === 'string' && value.trim() ? value : null;

const normalizeFieldType = (value: unknown): string => {
  const raw = typeof value === 'string' && value.trim() ? value.trim() : 'Data';
  return LEGACY_FIELD_TYPE_MAP[raw.toLowerCase()] ?? raw;
};

const flattenSections = (sections: LooseSection[] | undefined): LooseField[] =>
  (sections ?? []).flatMap(section =>
    (section.columns ?? []).flatMap(column => column.fields ?? [])
  );

const collectFields = (schema: LooseSchema): LooseField[] => {
  const stepFields = Array.isArray(schema.steps)
    ? (schema.steps as unknown as LooseStep[]).flatMap(step => flattenSections(step.sections))
    : [];
  const rootFields = flattenSections(schema.sections as unknown as LooseSection[] | undefined);

  return [...rootFields, ...stepFields];
};

const mapField = (field: LooseField): BaobabExtractedFieldContract | null => {
  const fieldtype = normalizeFieldType(field['fieldtype']);
  if (UI_ONLY_FIELD_TYPES.has(fieldtype.toLowerCase())) {
    return null;
  }

  return {
    field_id: String(field['field_id'] ?? field['id'] ?? field['fieldname'] ?? ''),
    fieldname: String(field['fieldname'] ?? ''),
    label: String(field['label'] ?? field['fieldname'] ?? ''),
    fieldtype,
    required: toBoolean(field['required'] ?? field['mandatory'] ?? field['reqd']),
    default_value: field['default'] ?? field['default_value'] ?? null,
    indexed: toBoolean(field['indexed']),
    in_list_view: toBoolean(field['in_list_view']),
    unique: toBoolean(field['unique']),
    virtual: toBoolean(field['virtual']),
    options: toNullableString(field['options']),
    fetch_from: toNullableString(field['fetch_from']),
    no_copy: toBoolean(field['no_copy'])
  };
};

export const extractBaobabContract = (
  schema: DocumentDefinition
): BaobabExtractedSchemaContract => {
  const source = schema as LooseSchema;
  const metadata = (source.metadata ?? {}) as Record<string, unknown>;
  const fields = collectFields(source)
    .map(mapField)
    .filter((field): field is BaobabExtractedFieldContract => field !== null);
  const documentType = String(source.name ?? 'Document');

  return {
    document_type: documentType,
    resource_label: String(source.description ?? metadata['resource_label'] ?? documentType),
    module: String(source.module ?? metadata['module'] ?? 'core'),
    // Baobab names every table: tab and the document name.
    table_name: `tab${documentType.replace(/[^A-Za-z0-9]/g, '')}`,
    tenant_scoped: source['tenant_scoped'] !== false && metadata['tenant_scoped'] !== false,
    autoname: toNullableString(source['autoname'] ?? metadata['autoname']),
    track_changes: toBoolean(source['track_changes'] ?? metadata['track_changes']),
    user_cannot_create: toBoolean(source['user_cannot_create'] ?? metadata['user_cannot_create']),
    virtual_document: toBoolean(source['virtual_document'] ?? metadata['virtual_document']),
    persistence_adapter: toNullableString(source['persistence_adapter'] ?? metadata['persistence_adapter']),
    is_child_table: toBoolean(source['is_child_table'] ?? metadata['is_child_table']),
    single: toBoolean(source['single'] ?? metadata['single']),
    fields
  };
};
