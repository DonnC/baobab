import { DocumentDefinition, DocumentField } from 'vant-flow';

const DEFAULT_LINK_MAPPING = {
  id: 'id',
  title: 'title',
  description: 'description'
};

const cloneField = (field: DocumentField): DocumentField => {
  const cloned = structuredClone(field);
  if (cloned.fieldtype !== 'Link' || typeof cloned.options !== 'string' || !cloned.options.trim()) {
    return cloned;
  }

  return {
    ...cloned,
    link_config: {
      data_source: `baobab://document/${cloned.options.trim()}`,
      method: 'GET',
      cache: true,
      min_query_length: 0,
      page_size: 20,
      mapping: DEFAULT_LINK_MAPPING,
      ...(cloned.link_config ?? {})
    }
  };
};

const cloneColumns = (columns: { id: string; fields: DocumentField[] }[]) =>
  columns.map(column => ({
    ...column,
    fields: column.fields.map(field => cloneField(field))
  }));

export const applyBaobabRuntimeHints = (schema: DocumentDefinition): DocumentDefinition => ({
  ...structuredClone(schema),
  sections: schema.sections.map(section => ({
    ...section,
    columns: cloneColumns(section.columns)
  }))
});

export const updateSchemaDocumentMetadata = (
  schema: DocumentDefinition,
  patch: Partial<Record<'autoname' | 'track_changes', unknown>>
): DocumentDefinition => {
  const cloned = structuredClone(schema) as DocumentDefinition & {
    metadata?: Record<string, unknown>;
  };

  cloned.metadata = {
    ...(cloned.metadata ?? {}),
    ...patch
  };

  return {
    ...cloned,
    ...patch
  };
};
