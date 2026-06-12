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

const APP_ACCENT_BY_ID: Record<string, string> = {
  task: 'emerald'
};

const DEFAULT_ACCENTS = ['emerald', 'blue', 'amber', 'violet', 'cyan', 'rose'];

const DOC_DESCRIPTION = 'Open the list view, create records, or jump into Vant authoring.';

const resolveAccent = (value: string, fallback: string): string => {
  if (/project|task|timesheet/i.test(value)) {
    return 'emerald';
  }
  if (/user|role|permission/i.test(value)) {
    return 'violet';
  }
  if (/comment|file|version|workflow/i.test(value)) {
    return 'blue';
  }

  return fallback;
};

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

const toDocumentSummary = (
  schema: BaobabResourceDefinition,
  appIds: Set<string>,
  fallbackAccent: string
): WorkspaceDocumentSummary => ({
  doctype: schema.resource_name,
  label: schema.resource_label,
  module: schema.module,
  description: DOC_DESCRIPTION,
  icon: resolveIcon(schema.resource_name, 'folder'),
  accent: resolveAccent(schema.resource_name, fallbackAccent),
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
  const schemaMap = new Map(schemas.map(schema => [schema.resource_name, schema]));
  const appSections: WorkspaceAppSection[] = apps
    .map((app, index) => {
      const accent = APP_ACCENT_BY_ID[app.appId] ?? DEFAULT_ACCENTS[index % DEFAULT_ACCENTS.length];
      const documents = status.loaded_doctypes
        .map(doctype => schemaMap.get(doctype))
        .filter((schema): schema is BaobabResourceDefinition => !!schema && schema.module === app.appId)
        .map(schema => toDocumentSummary(schema, appIds, accent))
        .sort(sortDocuments);

      return {
        appId: app.appId,
        appLabel: app.appLabel,
        icon: APP_ICON_BY_ID[app.appId] ?? resolveIcon(app.appLabel, 'layers'),
        accent,
        documents
      };
    })
    .filter(section => section.documents.length > 0);

  const systemDocuments = status.loaded_doctypes
    .map(doctype => schemaMap.get(doctype))
    .filter((schema): schema is BaobabResourceDefinition => !!schema && !appIds.has(schema.module))
    .map(schema => toDocumentSummary(schema, appIds, 'slate'))
    .sort(sortDocuments);

  return {
    appSections,
    systemDocuments,
    totalDocuments: status.loaded_doctypes.length,
    totalApps: apps.length
  };
};
