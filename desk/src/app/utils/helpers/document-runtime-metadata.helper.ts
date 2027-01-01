import { WorkspaceDocumentSummary } from '../../data-access/models/baobab-api.models';

export interface BaobabDocumentChoice {
  value: string;
  label: string;
  module: string;
  isSystem: boolean;
  isChild: boolean;
  /** Offered when a field fills from a link to this document. */
  fields?: LinkedField[];
}

export type LinkedFields = Readonly<Record<string, LinkedField[]>>;

/** Ready-made limits on which records of a document a Link may choose, by document type. */
export type FilterPresets = Readonly<Record<string, Array<{ label: string; filters: Record<string, string | number> }>>>;

export interface LinkedField {
  value: string;
  label: string;
  type?: string;
}

const toChoice = (document: WorkspaceDocumentSummary): BaobabDocumentChoice => ({
  value: document.documentType,
  label: document.label,
  module: document.module,
  isSystem: document.isSystem,
  isChild: Boolean(document.isChild)
});

export const buildBaobabDocumentChoices = (
  documents: WorkspaceDocumentSummary[] | null | undefined
): BaobabDocumentChoice[] => {
  if (!documents) {
    return [];
  }

  return documents
    .map(toChoice)
    .sort((left, right) => left.label.localeCompare(right.label));
};

export const mergeRuntimeMetadataWithDocumentChoices = (
  metadata: Record<string, unknown> | null | undefined,
  documents: WorkspaceDocumentSummary[] | null | undefined,
  linkedFields: LinkedFields = {},
  presets: FilterPresets = {}
): Record<string, unknown> => {
  const base = metadata ?? {};
  const existingBaobab =
    base['baobab'] && typeof base['baobab'] === 'object' && !Array.isArray(base['baobab'])
      ? (base['baobab'] as Record<string, unknown>)
      : {};

  const choices = buildBaobabDocumentChoices(documents).map(choice => ({ ...choice, fields: linkedFields[choice.value],
    filter_presets: presets[choice.value] }));
  // The builder reads `documents`; client scripts written earlier read `baobab.documents`.
  return {
    ...base,
    documents: choices,
    baobab: {
      ...existingBaobab,
      documents: choices
    }
  };
};
