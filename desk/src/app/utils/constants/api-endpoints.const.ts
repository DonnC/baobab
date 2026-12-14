export const API_BASE_URL = '';
export const WS_BASE_PATH = '/baobab-ws';
export const SYSTEM_STATUS_PATH = '/api/system/status';
export const SYSTEM_APPS_PATH = '/api/system/apps';
export const DOCUMENT_API_PREFIX = '/api/document';
export const DOCUMENT_TYPE_API_PREFIX = '/api/core/document';
export const DOCUMENT_SCHEMA_SUFFIX = 'schema';
export const DOCUMENT_AUTHORING_SUFFIX = 'authoring';
export const DOCUMENT_CLIENT_SCRIPT_SUFFIX = 'client-script';
export const DOCUMENT_FORM_RUNTIME_SUFFIX = 'form-runtime';
export const FILE_UPLOAD_PATH = '/api/core/files/upload';
export const SECRET_STAGE_PATH = '/api/secrets/stage';
export const WEB_PAGE_RESOLVE_PATH = '/api/web-pages/resolve';
export const WEB_PAGE_PUBLIC_RESOLVE_PATH = '/api/web-pages/public/resolve';
export const buildFileMetadataPath = (fileId: string): string => `/api/core/files/${encodeURIComponent(fileId)}`;
export const buildFileContentPath = (fileId: string): string =>
  `/api/core/files/${encodeURIComponent(fileId)}/content`;

export const buildDocumentCollectionPath = (documentType: string): string =>
  `${DOCUMENT_API_PREFIX}/${encodeURIComponent(documentType)}`;

export const buildDocumentItemPath = (documentType: string, name: string): string =>
  `${buildDocumentCollectionPath(documentType)}/${encodeURIComponent(name)}`;

export const buildDocumentSchemaPath = (documentType: string): string =>
  `${DOCUMENT_TYPE_API_PREFIX}/${encodeURIComponent(documentType)}/${DOCUMENT_SCHEMA_SUFFIX}`;

export const buildDocumentAuthoringPath = (documentType: string): string =>
  `${DOCUMENT_TYPE_API_PREFIX}/${encodeURIComponent(documentType)}/${DOCUMENT_AUTHORING_SUFFIX}`;

export const buildDocumentDefinitionPath = (documentType: string): string =>
  `${DOCUMENT_TYPE_API_PREFIX}/${encodeURIComponent(documentType)}/${DOCUMENT_AUTHORING_SUFFIX}`;

export const buildDocumentClientScriptPath = (documentType: string): string =>
  `${DOCUMENT_TYPE_API_PREFIX}/${encodeURIComponent(documentType)}/${DOCUMENT_CLIENT_SCRIPT_SUFFIX}`;

export const DOCUMENT_CUSTOMIZATIONS_SUFFIX = 'customizations';

/** Every app's customization of a document; with an app id, that app's own. */
export const buildDocumentCustomizationsPath = (documentType: string, appId?: string): string =>
  `${DOCUMENT_TYPE_API_PREFIX}/${encodeURIComponent(documentType)}/${DOCUMENT_CUSTOMIZATIONS_SUFFIX}`
  + (appId ? `/${encodeURIComponent(appId)}` : '');

export const buildDocumentFormRuntimePath = (documentType: string): string =>
  `${DOCUMENT_TYPE_API_PREFIX}/${encodeURIComponent(documentType)}/${DOCUMENT_FORM_RUNTIME_SUFFIX}`;
