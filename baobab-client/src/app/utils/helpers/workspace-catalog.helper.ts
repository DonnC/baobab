import {
  BaobabAppSummary,
  BaobabResourceDefinition,
  BaobabSystemStatus,
  WorkspaceAppSection,
  WorkspaceCatalog,
  WorkspaceDocumentSummary
} from '../../data-access/models/baobab-api.models';
import { IconName } from '../../shared/ui/icon/icon.component';
import { EDITABLE_CORE_DOCUMENTS } from '../constants/ui-shell.const';

const APP_ICON_BY_ID: Record<string, IconName> = {
  task: 'blocks'
};

const APP_ACCENT_BY_ID: Record<string, string> = {
  task: 'emerald'
};

const DEFAULT_ACCENTS = ['emerald', 'blue', 'amber', 'violet', 'cyan', 'rose'];

const APP_DESCRIPTION_BY_ID: Record<string, string> = {
  task: 'Projects, tasks, timesheets, and delivery planning.'
};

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

const sortDocuments = (left: WorkspaceDocumentSummary, right: WorkspaceDocumentSummary): number =>
  left.label.localeCompare(right.label);

const SYSTEM_DOCUMENT_NAMES = new Set([
  'BackgroundJob',
  'ClientScript',
  'Comment',
  'File',
  'InstalledApp',
  'InstalledAppEvent',
  'Role',
  'RolePermission',
  'User',
  'Version',
  'WorkflowAction'
]);

const toSystemDocumentSummary = (resourceName: string): WorkspaceDocumentSummary => ({
  doctype: resourceName,
  label: resourceName,
  module: 'core',
  description: 'Framework-managed document.',
  icon: resolveIcon(resourceName, 'database'),
  accent: resolveAccent(resourceName, 'slate'),
  isSystem: true,
  canCreate: false,
  canDesign: EDITABLE_CORE_DOCUMENTS.has(resourceName)
});

export const canManageDocument = (doctype: string, module: string): boolean =>
  module !== 'core' || EDITABLE_CORE_DOCUMENTS.has(doctype);

export const buildWorkspaceCatalog = (
  status: BaobabSystemStatus,
  apps: BaobabAppSummary[]
): WorkspaceCatalog => ({
  appSections: apps.map((app, index) => ({
    appId: app.appId,
    appLabel: app.appLabel,
    icon: APP_ICON_BY_ID[app.appId] ?? resolveIcon(app.appLabel, 'layers'),
    accent: APP_ACCENT_BY_ID[app.appId] ?? DEFAULT_ACCENTS[index % DEFAULT_ACCENTS.length],
    description:
      APP_DESCRIPTION_BY_ID[app.appId] ??
      `Open the ${app.appLabel} workspace and continue authoring documents.`
  })),
  systemDocuments: status.loaded_doctypes
    .filter(doctype => SYSTEM_DOCUMENT_NAMES.has(doctype))
    .map(toSystemDocumentSummary)
    .sort(sortDocuments),
  totalDocuments: status.loaded_doctypes.length,
  totalApps: apps.length
});

export const buildModuleDocumentSummaries = (
  appId: string,
  schemas: BaobabResourceDefinition[]
): WorkspaceDocumentSummary[] =>
  schemas
    .filter(schema => schema.module === appId)
    .map(schema => ({
      doctype: schema.resource_name,
      label: schema.resource_label,
      module: schema.module,
      description: 'Open the list view, create records, or continue form authoring.',
      icon: resolveIcon(schema.resource_name, 'folder'),
      accent: resolveAccent(schema.resource_name, APP_ACCENT_BY_ID[appId] ?? 'slate'),
      isSystem: schema.module === 'core',
      canCreate: schema.module !== 'core',
      canDesign: canManageDocument(schema.resource_name, schema.module)
    }))
    .sort(sortDocuments);
