import { WorkspaceCatalog, WorkspaceDocumentSummary } from '../../data-access/models/baobab-api.models';

export interface BaobabDocumentChoice {
  value: string;
  label: string;
  module: string;
  isSystem: boolean;
}

const toChoice = (document: WorkspaceDocumentSummary): BaobabDocumentChoice => ({
  value: document.doctype,
  label: document.label,
  module: document.module,
  isSystem: document.isSystem
});

export const buildBaobabDocumentChoices = (
  workspace: WorkspaceCatalog | null | undefined
): BaobabDocumentChoice[] => {
  if (!workspace) {
    return [];
  }

  return [...workspace.appSections.flatMap(section => section.documents), ...workspace.systemDocuments]
    .map(toChoice)
    .sort((left, right) => left.label.localeCompare(right.label));
};

export const mergeRuntimeMetadataWithDocumentChoices = (
  metadata: Record<string, unknown> | null | undefined,
  workspace: WorkspaceCatalog | null | undefined
): Record<string, unknown> => {
  const base = metadata ?? {};
  const existingBaobab =
    base['baobab'] && typeof base['baobab'] === 'object' && !Array.isArray(base['baobab'])
      ? (base['baobab'] as Record<string, unknown>)
      : {};

  return {
    ...base,
    baobab: {
      ...existingBaobab,
      documents: buildBaobabDocumentChoices(workspace)
    }
  };
};
