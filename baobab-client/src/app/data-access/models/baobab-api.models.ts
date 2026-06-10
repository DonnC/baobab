import type { DocumentDefinition } from 'vant-flow';

export interface RequestContext {
  tenantId: string;
  actor: string;
  accessToken: string | null;
}

export interface BaobabAppSummary {
  appId: string;
  appName: string;
  appLabel: string;
  version: string;
  enabled: boolean;
  installed: boolean;
}

export interface BaobabSystemStatus {
  project: string;
  phase: string;
  mode: string;
  loaded_apps: string[];
  loaded_documents: string[];
  loaded_doctypes: string[];
}

export interface BaobabFieldDefinition {
  field_id: string;
  fieldname: string;
  label: string;
  fieldtype: string;
  storage: string;
  required: boolean;
  default_value?: unknown;
  indexed?: boolean;
  in_list_view?: boolean;
  options?: string | null;
}

export interface BaobabResourceDefinition {
  resource_name: string;
  resource_label: string;
  module: string;
  table_name: string;
  tenant_scoped: boolean;
  autoname: string | null;
  track_changes: boolean;
  fields: BaobabFieldDefinition[];
}

export interface BaobabExtractedFieldContract {
  field_id: string;
  fieldname: string;
  label: string;
  fieldtype: string;
  required: boolean;
  default_value?: unknown;
  indexed: boolean;
  in_list_view: boolean;
  unique: boolean;
  virtual: boolean;
  options?: string | null;
}

export interface BaobabExtractedSchemaContract {
  document_type: string;
  resource_label: string;
  module: string;
  table_name: string | null;
  tenant_scoped: boolean;
  autoname: string | null;
  track_changes: boolean;
  is_child_doctype: boolean;
  fields: BaobabExtractedFieldContract[];
}

export interface BaobabClientScriptDefinition {
  script: string;
  enabled: boolean;
  version: string | null;
  metadata?: Record<string, unknown> | null;
}

export interface BaobabDocTypeAuthoringRecord {
  document_type: string;
  vant_schema: DocumentDefinition;
  extracted_schema: BaobabExtractedSchemaContract;
  client_script: BaobabClientScriptDefinition | null;
}

export interface BaobabDocTypeAuthoringRequest {
  vant_schema: DocumentDefinition;
  extracted_schema: BaobabExtractedSchemaContract;
  client_script: BaobabClientScriptDefinition | null;
}

export interface BaobabErrorResponse {
  timestamp: string;
  status: number;
  error: string;
  message: string;
  path: string;
  code: string;
}

export type BaobabDocument = Record<string, unknown>;
