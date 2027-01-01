import type { DocumentDefinition, VfFormCustomization } from 'vant-flow';

export interface RequestContext {
  tenantId: string;
  actor: string;
  accessToken: string | null;
}

/** How each field is shown, by field name: `GET /api/core/document/{document}/field-types`. */
export type FieldTypes = Record<string, { fieldtype: string; options?: string }>;

/** A document type as menus and home pages show it, without its fields: `GET /api/core/document`. */
export interface BaobabDocumentSummary {
  resource_name: string;
  resource_label: string;
  module: string;
  single: boolean;
  user_cannot_create: boolean;
  virtual_document: boolean;
  /** Held by another document as table rows, so it opens inside its parent. */
  child: boolean;
  /** A workflow governs this type. */
  workflow?: boolean;
}

export interface BaobabAppSummary {
  appId: string;
  appName: string;
  appLabel: string;
  version: string;
  enabled: boolean;
  installed: boolean;
}

export interface BaobabCurrentUser {
  actor: string;
  email: string;
  display_name: string;
  enabled: boolean;
  status: string;
  roles: string[];
  primary_role: string | null;
}

export interface BaobabModulePermission {
  access: boolean;
  design: boolean;
}

export interface BaobabDocumentPermission {
  access: boolean;
  read: boolean;
  create: boolean;
  write: boolean;
  delete: boolean;
  design: boolean;
}

export interface BaobabSystemCapabilities {
  authoring_mutation: boolean;
  core_document_authoring: boolean;
}

export interface BaobabSecuritySummary {
  current_user: BaobabCurrentUser;
  modules: Record<string, BaobabModulePermission>;
  documents: Record<string, BaobabDocumentPermission>;
}

export interface BaobabSystemStatus {
  project: string;
  /** The running framework version. */
  version?: string;
  phase: string;
  mode: string;
  capabilities: BaobabSystemCapabilities;
  loaded_apps: string[];
  loaded_documents: string[];
  loaded_document_types: string[];
  security: BaobabSecuritySummary;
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
  fetch_from?: string | null;
  unique?: boolean;
  no_copy?: boolean;
}

/** A document type whose records form a tree; see the framework's tree settings. */
export interface BaobabTreeSettings {
  parent_field: string;
  group_field?: string | null;
  order_field?: string | null;
  code_field?: string | null;
  badge_field?: string | null;
  /** Up to 3 fields shown on the right of the tree. */
  value_fields?: string[];
  max_depth?: number | null;
}

/** A record named in a tree answer: its id, name and title. */
export interface BaobabTreeNodeRef {
  id: string;
  name: string;
  title: string;
}

export interface BaobabResourceDefinition {
  /** Set when records of this type form a tree. */
  tree?: BaobabTreeSettings | null;
  /** Set when records of this type are final once submitted: drafts submit, submitted records cancel and amend. */
  submittable?: boolean;
  read_only?: boolean;
  resource_name: string;
  resource_label: string;
  module: string;
  table_name: string;
  tenant_scoped: boolean;
  autoname: string | null;
  track_changes: boolean;
  user_cannot_create?: boolean;
  virtual_document?: boolean;
  persistence_adapter?: string | null;
  /** One record per workspace, named after the type, opened directly as a form. */
  single?: boolean;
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
  fetch_from?: string | null;
  no_copy?: boolean;
}

export interface BaobabExtractedSchemaContract {
  document_type: string;
  resource_label: string;
  module: string;
  table_name: string | null;
  tenant_scoped: boolean;
  autoname: string | null;
  track_changes: boolean;
  user_cannot_create?: boolean;
  virtual_document: boolean;
  persistence_adapter: string | null;
  is_child_table: boolean;
  single?: boolean;
  fields: BaobabExtractedFieldContract[];
}

export interface BaobabClientScriptDefinition {
  script: string;
  enabled: boolean;
  version: string | null;
  metadata?: Record<string, unknown> | null;
}

export interface BaobabScriptEditorDescriptor {
  provider: string;
  language: string;
  runtime_api: string;
  autocomplete: boolean;
  preview_supported: boolean;
}

export interface BaobabDocumentRuntimeDescriptor {
  document_type: string;
  vant_schema: DocumentDefinition;
  document_schema: BaobabResourceDefinition;
  client_script: BaobabClientScriptDefinition | null;
  script_editor: BaobabScriptEditorDescriptor;
  runtime_metadata: Record<string, unknown>;
  /** Other apps' additions to vant_schema, in the order they apply. */
  customizations?: VfFormCustomization[];
}

/** An app that may appear on the customize screen; editable when its source is in this workspace. */
export interface BaobabCustomizingApp {
  app_id: string;
  label: string;
  editable: boolean;
  /** How this app's field names start, e.g. `custom_fvd_stock_`. */
  field_prefix: string;
}

export interface BaobabCustomizationView {
  document_type: string;
  vant_schema: DocumentDefinition;
  customizations: VfFormCustomization[];
  apps: BaobabCustomizingApp[];
}

export interface BaobabStoredMedia {
  name: string;
  url?: string;
  size?: number;
  type?: string;
  fileId: string;
  metadata?: Record<string, unknown>;
  downloadUrl?: string;
}

export interface WorkspaceDocumentSummary {
  documentType: string;
  label: string;
  module: string;
  description: string;
  icon: string;
  accent: string;
  isSystem: boolean;
  isChild?: boolean;
  canCreate?: boolean;
  canDesign?: boolean;
  canRead?: boolean;
  canWrite?: boolean;
  canDelete?: boolean;
}

export interface WorkspaceAppSection {
  appId: string;
  appLabel: string;
  icon: string;
  accent: string;
  description: string;
}

export interface WorkspaceCatalog {
  appSections: WorkspaceAppSection[];
  systemDocuments: WorkspaceDocumentSummary[];
  totalDocuments: number;
  totalApps: number;
}

export interface RealtimeMessage<T = Record<string, unknown>> {
  category: string | null;
  title: string | null;
  message: string | null;
  actionUrl: string | null;
  documentType: string | null;
  documentName: string | null;
  createdAt: string;
  payload: T;
}

export interface BaobabDocumentAuthoringRecord {
  document_type: string;
  vant_schema: DocumentDefinition;
  extracted_schema: BaobabExtractedSchemaContract;
  client_script: BaobabClientScriptDefinition | null;
}

export interface BaobabDocumentAuthoringRequest {
  vant_schema: DocumentDefinition;
  extracted_schema: BaobabExtractedSchemaContract;
  client_script: BaobabClientScriptDefinition | null;
}

export interface BaobabAppPages {
  web_pages: { title: string; route_path: string }[];
  portals: { id: string; title: string; url: string }[];
}

export interface BaobabWebPageRuntime {
  name: string;
  title: string;
  module: string;
  route_path: string;
  enabled: boolean;
  is_public: boolean;
  /** "Desk" shows the page inside Desk with its sidebar and top bar; otherwise it fills the window. */
  show_in?: 'Own page' | 'Desk' | null;
  template?: string | null;
  script?: string | null;
  styles?: string | null;
  metadata?: Record<string, unknown> | null;
}

export type BaobabDocument = Record<string, unknown>;

export interface BaobabDisplayAwareDocument extends BaobabDocument {
  __display?: Record<string, string>;
}
