export const API_BASE_URL = '';
export const WS_BASE_PATH = '/baobab-ws';
export const SYSTEM_STATUS_PATH = '/api/system/status';
export const SYSTEM_APPS_PATH = '/api/system/apps';
export const DOCUMENT_API_PREFIX = '/api/document';
export const DOCTYPE_API_PREFIX = '/api/core/document';
export const LEGACY_DOCTYPE_API_PREFIX = '/api/core/doctype';
export const DOCUMENT_SCHEMA_SUFFIX = 'schema';
export const DOCUMENT_AUTHORING_SUFFIX = 'authoring';
export const DOCUMENT_CLIENT_SCRIPT_SUFFIX = 'client-script';
export const DOCUMENT_FORM_RUNTIME_SUFFIX = 'form-runtime';
export const FILE_UPLOAD_PATH = '/api/core/files/upload';
export const WEB_PAGE_RESOLVE_PATH = '/api/web-pages/resolve';
export const WEB_PAGE_PUBLIC_RESOLVE_PATH = '/api/web-pages/public/resolve';
export const buildFileMetadataPath = (fileId: string): string => `/api/core/files/${encodeURIComponent(fileId)}`;
export const buildFileContentPath = (fileId: string): string =>
  `/api/core/files/${encodeURIComponent(fileId)}/content`;

export const buildDocumentCollectionPath = (doctype: string): string =>
  `${DOCUMENT_API_PREFIX}/${encodeURIComponent(doctype)}`;

export const buildDocumentItemPath = (doctype: string, name: string): string =>
  `${buildDocumentCollectionPath(doctype)}/${encodeURIComponent(name)}`;

export const buildDocumentSchemaPath = (doctype: string): string =>
  `${DOCTYPE_API_PREFIX}/${encodeURIComponent(doctype)}/${DOCUMENT_SCHEMA_SUFFIX}`;

export const buildDocumentAuthoringPath = (doctype: string): string =>
  `${DOCTYPE_API_PREFIX}/${encodeURIComponent(doctype)}/${DOCUMENT_AUTHORING_SUFFIX}`;

export const buildDocumentDefinitionPath = (doctype: string): string =>
  `${DOCTYPE_API_PREFIX}/${encodeURIComponent(doctype)}/${DOCUMENT_AUTHORING_SUFFIX}`;

export const buildDocumentClientScriptPath = (doctype: string): string =>
  `${DOCTYPE_API_PREFIX}/${encodeURIComponent(doctype)}/${DOCUMENT_CLIENT_SCRIPT_SUFFIX}`;

export const buildDocumentFormRuntimePath = (doctype: string): string =>
  `${DOCTYPE_API_PREFIX}/${encodeURIComponent(doctype)}/${DOCUMENT_FORM_RUNTIME_SUFFIX}`;
