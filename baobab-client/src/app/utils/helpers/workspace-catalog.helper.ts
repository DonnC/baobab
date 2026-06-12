import {
  BaobabAppSummary,
  BaobabResourceDefinition,
  BaobabSystemStatus,
  WorkspaceAppSection,
  WorkspaceCatalog,
  WorkspaceDocumentSummary
} from '../../data-access/models/baobab-api.models';
import { IconName } from '../../shared/ui/icon/icon.component';

const APP_ICON_BY_ID: Record<string, IconName> = {
  task: 'blocks'
};

const DOC_DESCRIPTION = 'Open the list view, create records, or jump into Vant authoring.';

const resolveIcon = (value: string, fallback: IconName): IconName => {
  if (/task|todo|project/i.test(value)) {
    return 'blocks';
  }
  if (/user|role|auth|permission/i.test(value)) {
    return 'database';
  }
  if (/setting|config|meta|schema/i.test(value)) {
    return 'sparkles';
  }

  return fallback;
};

const toDocumentSummary = (schema: BaobabResourceDefinition, appIds: Set<string>): WorkspaceDocumentSummary => ({
  doctype: schema.resource_name,
  label: schema.resource_label,
  module: schema.module,
  description: DOC_DESCRIPTION,
  icon: resolveIcon(schema.resource_name, 'folder'),
  isSystem: !appIds.has(schema.module)
});

const sortDocuments = (left: WorkspaceDocumentSummary, right: WorkspaceDocumentSummary): number =>
  left.label.localeCompare(right.label);

export const buildWorkspaceCatalog = (
  status: BaobabSystemStatus,
  apps: BaobabAppSummary[],
  schemas: BaobabResourceDefinition[]
): WorkspaceCatalog => {
  const appIds = new Set(apps.map(app => app.appId));
  const byDoctype = new Map(schemas.map(schema => [schema.resource_name, toDocumentSummary(schema, appIds)]));
  const appSections: WorkspaceAppSection[] = apps
    .map(app => ({
      appId: app.appId,
      appLabel: app.appLabel,
      icon: APP_ICON_BY_ID[app.appId] ?? resolveIcon(app.appLabel, 'layers'),
      documents: status.loaded_doctypes
        .map(doctype => byDoctype.get(doctype))
        .filter((doc): doc is WorkspaceDocumentSummary => !!doc && doc.module === app.appId)
        .sort(sortDocuments)
    }))
    .filter(section => section.documents.length > 0);

  const systemDocuments = status.loaded_doctypes
    .map(doctype => byDoctype.get(doctype))
    .filter((doc): doc is WorkspaceDocumentSummary => !!doc && doc.isSystem)
    .sort(sortDocuments);

  return {
    appSections,
    systemDocuments,
    totalDocuments: status.loaded_doctypes.length,
    totalApps: apps.length
  };
};
