import { WorkspaceDocumentSummary } from '../../data-access/models/baobab-api.models';

export interface BaobabDocumentChoice {
  value: string;
  label: string;
  module: string;
  isSystem: boolean;
  isChild: boolean;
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
  documents: WorkspaceDocumentSummary[] | null | undefined
): Record<string, unknown> => {
  const base = metadata ?? {};
  const existingBaobab =
    base['baobab'] && typeof base['baobab'] === 'object' && !Array.isArray(base['baobab'])
      ? (base['baobab'] as Record<string, unknown>)
      : {};

  const choices = buildBaobabDocumentChoices(documents);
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
