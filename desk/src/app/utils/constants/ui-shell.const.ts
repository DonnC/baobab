export const DEFAULT_LIST_PAGE_SIZE = 20;
export const SIDEBAR_COLLAPSED_WIDTH = '5.5rem';
export const SIDEBAR_EXPANDED_WIDTH = '18rem';
export const DEFAULT_TENANT_ID = 'default';
export const LEGACY_DEFAULT_TENANT_ID = 'tenant-alpha';
export const SYSTEM_DATE_TIME_FORMAT = 'dd-MM-yyyy HH:mm';
export const SYSTEM_DATE_FORMAT = 'dd-MM-yyyy';
export const EDITABLE_CORE_DOCUMENTS = new Set<string>(['ClientScript']);
/** Records Baobab writes itself; they cannot be customized (mirrors BaobabConstants.Resources.SERVER_MANAGED). */
export const SERVER_MANAGED_DOCUMENTS = new Set<string>([
  'BackgroundJob', 'ExceptionLog', 'Version', 'SystemMetric', 'AuditEvent',
  'InstalledApp', 'InstalledAppEvent', 'WorkflowAction', 'AutomationRun', 'AutomationBot',
  'AiConversation', 'AiMessage', 'Notification', 'NotificationDelivery', 'NotificationPreference', 'UserNotification', 'AppHome'
]);
