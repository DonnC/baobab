import {
  BaobabAppSummary,
  BaobabDocumentPermission,
  BaobabModulePermission,
  BaobabResourceDefinition,
  BaobabSystemStatus,
  WorkspaceAppSection,
  WorkspaceCatalog,
  WorkspaceDocumentSummary
} from '../../data-access/models/baobab-api.models';
import { IconName } from '../../shared/ui/icon/icon.component';
import { EDITABLE_CORE_DOCUMENTS, SERVER_MANAGED_DOCUMENTS } from '../constants/ui-shell.const';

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
  'ConnectedApp',
  'ExceptionLog',
  'File',
  'InstalledApp',
  'InstalledAppEvent',
  'Notification',
  'NotificationChannel',
  'NotificationDelivery',
  'NotificationPreference',
  'NotificationRule',
  'NotificationTemplate',
  'Role',
  'RolePermission',
  'User',
  'UserNotification',
  'Version',
  'WebPage',
  'WorkflowAction'
]);

const emptyModulePermission = (): BaobabModulePermission => ({
  access: false,
  design: false
});

const emptyDocumentPermission = (): BaobabDocumentPermission => ({
  access: false,
  read: false,
  create: false,
  write: false,
  delete: false,
  design: false
});

export const resolveModulePermission = (
  status: BaobabSystemStatus | null | undefined,
  moduleId: string
): BaobabModulePermission =>
  status?.security?.modules?.[moduleId] ?? emptyModulePermission();

export const resolveDocumentPermission = (
  status: BaobabSystemStatus | null | undefined,
  documentType: string
): BaobabDocumentPermission =>
  status?.security?.documents?.[documentType] ?? emptyDocumentPermission();

/** Someone who builds or runs the workspace: they can design a module or document. Plain users never see builder tools. */
export const isWorkspaceBuilder = (status: BaobabSystemStatus | null | undefined): boolean =>
  Object.values(status?.security?.modules ?? {}).some(permission => permission.design)
  || Object.values(status?.security?.documents ?? {}).some(permission => permission.design);

export const canManageDocument = (
  documentType: string,
  module: string,
  status?: BaobabSystemStatus | null
): boolean => {
  const documentPermission = resolveDocumentPermission(status, documentType);
  if (documentPermission.design) {
    return true;
  }

  const modulePermission = resolveModulePermission(status, module);
  return modulePermission.design
    || (isWorkspaceBuilder(status) && (module !== 'core' || EDITABLE_CORE_DOCUMENTS.has(documentType)));
};

/** In builder mode, a designer may add an app's fields to any document except records Baobab writes itself. */
export const canCustomizeDocument = (
  documentType: string,
  module: string,
  status?: BaobabSystemStatus | null
): boolean =>
  Boolean(status?.capabilities?.authoring_mutation)
  && !SERVER_MANAGED_DOCUMENTS.has(documentType)
  && (resolveDocumentPermission(status, documentType).design || resolveModulePermission(status, module).design);

const toDocumentSummary = (
  schema: Pick<BaobabResourceDefinition, 'resource_name' | 'resource_label' | 'module' | 'user_cannot_create' | 'single'>,
  status: BaobabSystemStatus,
  description: string,
  isSystem: boolean
): WorkspaceDocumentSummary => {
  const permission = resolveDocumentPermission(status, schema.resource_name);
  const userCannotCreate = Boolean(schema.user_cannot_create) || Boolean(schema.single);
  return {
    documentType: schema.resource_name,
    label: schema.resource_label,
    module: schema.module,
    description,
    icon: resolveIcon(schema.resource_name, isSystem ? 'database' : 'folder'),
    accent: resolveAccent(schema.resource_name, isSystem ? 'slate' : APP_ACCENT_BY_ID[schema.module] ?? 'slate'),
    isSystem,
    canCreate: permission.create && !userCannotCreate,
    canDesign: permission.design || (isSystem && EDITABLE_CORE_DOCUMENTS.has(schema.resource_name)),
    canRead: permission.read,
    canWrite: permission.write,
    canDelete: permission.delete
  };
};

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
  systemDocuments: status.loaded_document_types
    .filter(documentType => SYSTEM_DOCUMENT_NAMES.has(documentType))
    .map(documentType =>
      toDocumentSummary(
        {
          resource_name: documentType,
          resource_label: documentType,
          module: 'core'
        },
        status,
        'Framework-managed document.',
        true
      )
    )
    .sort(sortDocuments),
  totalDocuments: status.loaded_document_types.length,
  totalApps: apps.length
});

export const buildModuleDocumentSummaries = (
  appId: string,
  schemas: BaobabResourceDefinition[],
  status: BaobabSystemStatus
): WorkspaceDocumentSummary[] => {
  const children = childDocumentNames(schemas);
  return schemas
    .filter(schema => schema.module === appId)
    .map(schema => ({
      ...toDocumentSummary(schema, status, '', schema.module === 'core'),
      isChild: children.has(schema.resource_name)
    }))
    .sort(sortDocuments);
};

/** Documents another document holds as table rows. They are edited inside their parent, never on their own. */
export const childDocumentNames = (schemas: BaobabResourceDefinition[]): Set<string> =>
  new Set(
    schemas.flatMap(schema =>
      (schema.fields ?? [])
        .filter(field => String(field.fieldtype).toLowerCase() === 'table' && field.options)
        .map(field => String(field.options).trim())
    )
  );
