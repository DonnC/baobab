# Baobab Frontend Client Contract

This document is the bootstrap contract for the frontend developer building the core Baobab client app against the current backend.

It describes:

- the stable HTTP entrypoints exposed today
- the authoring endpoints used by the desk and dev mode
- the required request headers
- the document payload shape the backend returns today
- the full Vant authoring payload shape the backend now accepts
- the media upload contract used by Vant `mediaHandler`
- the current websocket/STOMP contract
- the gaps and caveats the frontend should account for while the backend continues to evolve

## Scope

This is based on the current runtime in:

- [BaobabDocumentController.java](/C:/Users/DEVELOPER/Documents/Personal/Personal/Projects/baobab/baobab-server/src/main/java/com/baobab/server/api/BaobabDocumentController.java:23)
- [BaobabMetadataController.java](/C:/Users/DEVELOPER/Documents/Personal/Personal/Projects/baobab/baobab-server/src/main/java/com/baobab/server/api/BaobabMetadataController.java:11)
- [BaobabSystemController.java](/C:/Users/DEVELOPER/Documents/Personal/Personal/Projects/baobab/baobab-server/src/main/java/com/baobab/server/api/BaobabSystemController.java:23)
- [BaobabWebSocketConfiguration.java](/C:/Users/DEVELOPER/Documents/Personal/Personal/Projects/baobab/baobab-server/src/main/java/com/baobab/server/realtime/BaobabWebSocketConfiguration.java:9)
- [RealtimeService.java](/C:/Users/DEVELOPER/Documents/Personal/Personal/Projects/baobab/baobab-core/src/main/java/com/baobab/core/realtime/RealtimeService.java:10)
- [DocumentService.java](/C:/Users/DEVELOPER/Documents/Personal/Personal/Projects/baobab/baobab-core/src/main/java/com/baobab/core/service/DocumentService.java:265)

## Base HTTP Assumption

The server listens on:

- `http://localhost:8080`

The current REST surface is under:

- `/api/system`
- `/api/core/document`
- `/api/core/doctype`
- `/api/document`
- `/api/resource`
- `/api/core/files`
- `/files/public`

## Required Headers

The frontend should always send these headers for document requests:

- `X-Baobab-Tenant`
- `X-Baobab-Actor`

Constants live in:

- [BaobabConstants.java](/C:/Users/DEVELOPER/Documents/Personal/Personal/Projects/baobab/baobab-core/src/main/java/com/baobab/core/utils/BaobabConstants.java:33)

Example:

```http
X-Baobab-Tenant: tenant-alpha
X-Baobab-Actor: alice@example.com
```

Current backend behavior:

- if tenant is missing, backend falls back to `default`
- if actor is missing, backend falls back to `system`

The frontend should not rely on those fallbacks for normal operation.

## File / Media Contract

Baobab now supports first-class Vant media uploads through the core `File` document.

The renderer should prefer `mediaHandler` over base64 for `Attach` fields.

### `POST /api/core/files/upload`

Purpose:

- accept multipart file uploads from Vant
- persist binary content through the configured storage provider
- create a canonical `File` document row in `tabFile`
- return a `VfStoredMedia`-compatible payload

Multipart form fields:

- `file`
- `documentType`
- `documentId` or `attachmentDraftId`
- `isPrivate`
- `folderPath` optional
- `storageProvider` optional

Important rule:

- for existing records, send the real document UUID in `documentId`
- for unsaved records, generate a frontend draft token and send it in `attachmentDraftId`
- when the document is later saved, include `__baobab_attachment_draft_id` in the save payload once so the backend rebinds uploaded `File` rows from draft token to the saved document UUID

Example response:

```json
{
  "name": "passport-scan.pdf",
  "url": "/api/core/files/2d5bbf3d-a783-49ea-a8c8-a693f6ae6a83/content",
  "size": 248102,
  "type": "application/pdf",
  "fileId": "2d5bbf3d-a783-49ea-a8c8-a693f6ae6a83",
  "metadata": {
    "attached_to_doctype": "Customer",
    "attached_to_id": "5d112fca-a907-4d43-b3ae-4df77d0b0ec7",
    "is_private": true,
    "storage_provider": "filesystem",
    "folder_path": "kyc/customer",
    "original_file_name": "passport-scan.pdf"
  },
  "downloadUrl": "/api/core/files/2d5bbf3d-a783-49ea-a8c8-a693f6ae6a83/download"
}
```

### `GET /api/core/files/{fileId}`

Purpose:

- resolve stored media metadata later when the frontend only has `fileId`

### `GET /api/core/files/{fileId}/content`

Purpose:

- authenticated inline preview/content URL
- suitable default for private files

### `GET /api/core/files/{fileId}/download`

Purpose:

- authenticated download URL with attachment disposition

### `GET /files/public/{tenantId}/{fileId}/{fileName}`

Purpose:

- public/shareable file URL
- suitable for images/files embedded in emails or public portals

Current storage behavior:

- default provider key is `filesystem`
- binaries are stored under `.baobab/files`
- the `File` record remains the canonical metadata row regardless of storage provider
- developers can register another backend storage provider and route uploads to it with `storageProvider`

Vant integration notes:

- `Attach` should use `mediaHandler`
- `Signature` may still return base64 when that is the desired behavior
- field-level upload hints can be passed through Baobab metadata such as `baobab.is_private`, `baobab.folder_path`, and `baobab.storage_provider`

## System Endpoints

### `GET /api/system/status`

Purpose:

- lightweight runtime bootstrap check
- list loaded apps
- list loaded documents

Example response:

```json
{
  "project": "baobab",
  "phase": "bootstrap",
  "mode": "backend-first-v1",
  "loaded_apps": ["task"],
  "loaded_documents": ["Project", "SubTaskItem", "Task", "Timesheet"],
  "loaded_doctypes": ["Project", "SubTaskItem", "Task", "Timesheet"]
}
```

### `GET /api/system/apps`

Purpose:

- list installed/loaded Baobab apps

Response shape:

```json
[
  {
    "appId": "task",
    "appName": "baobab-task",
    "appLabel": "Task",
    "version": "0.1.0",
    "enabled": true,
    "installed": true
  }
]
```

## Metadata / Schema Endpoints

### `GET /api/core/document/{documentType}/schema`

Alias:

- `GET /api/core/doctype/{documentType}/schema`

Purpose:

- fetch the authored BResource schema for one document type
- power dynamic form/grid generation on the frontend

Example:

```http
GET /api/core/document/Task/schema
```

Example response shape:

```json
{
  "resource_name": "Task",
  "resource_label": "Task",
  "module": "task",
  "table_name": "tabTask",
  "tenant_scoped": true,
  "autoname": "TSK-{YYYY}-{#####}",
  "track_changes": false,
  "fields": [
    {
      "field_id": "task-subject",
      "fieldname": "subject",
      "label": "Subject",
      "fieldtype": "data",
      "storage": "physical",
      "required": true
    }
  ]
}
```

Frontend expectations:

- `fieldtype = link` means render a lookup/reference UI
- `fieldtype = table` means render a grid/child-table UI
- `options` on a `link` or `table` field names the related document type

Important distinction:

- this endpoint returns the derived runtime `BResourceDefinition`
- it is not the full Vant authoring layout
- the frontend should use this for list/grid behavior, backend-aware metadata, and fallback rendering decisions

## DocType Authoring Endpoints

These are the endpoints the Baobab desk should use for developer-mode document authoring.

### `PUT /api/core/document/{documentType}/authoring`

Alias:

- `PUT /api/core/doctype/{documentType}/authoring`

Purpose:

- save the full Vant authoring schema
- save the extracted Baobab contract used by backend generation
- save the detached client script for the document
- refresh the runtime `BResourceDefinition` in the backend registry

Request body shape:

```json
{
  "vant_schema": {
    "name": "Inspection",
    "module": "quality",
    "sections": []
  },
  "extracted_schema": {
    "document_type": "Inspection",
    "resource_label": "Inspection",
    "module": "quality",
    "table_name": "tabInspection",
    "tenant_scoped": true,
    "autoname": "INSP-{#####}",
    "track_changes": true,
    "is_child_doctype": false,
    "fields": [
      {
        "field_id": "customer",
        "fieldname": "customer",
        "label": "Customer",
        "fieldtype": "Link",
        "required": true,
        "indexed": true,
        "in_list_view": true,
        "unique": false,
        "virtual": false,
        "options": "Customer"
      }
    ]
  },
  "client_script": {
    "script": "frappe.ui.form.on('Inspection', {});",
    "enabled": true,
    "version": "1"
  }
}
```

Important frontend rule:

- the full `vant_schema` is the UI source of truth
- the frontend should compute `extracted_schema` by replaying the helper export from the live Vant schema
- the frontend should not hand-author `extracted_schema` separately

### `GET /api/core/document/{documentType}/authoring`

Alias:

- `GET /api/core/doctype/{documentType}/authoring`

Purpose:

- fetch the saved Vant authoring payload for builder mode and full form rendering

Response shape:

```json
{
  "document_type": "Inspection",
  "vant_schema": {
    "name": "Inspection",
    "sections": []
  },
  "extracted_schema": {
    "document_type": "Inspection",
    "resource_label": "Inspection",
    "module": "quality",
    "table_name": "tabInspection",
    "tenant_scoped": true,
    "autoname": "INSP-{#####}",
    "track_changes": true,
    "is_child_doctype": false,
    "fields": []
  },
  "client_script": {
    "script": "frappe.ui.form.on('Inspection', {});",
    "enabled": true,
    "version": "1"
  }
}
```

Frontend usage:

- `vant_schema` feeds `vf-builder` and `vf-renderer`
- `client_script` is passed as a detached script source
- `extracted_schema` is useful for inspection and debug, but should be regenerated from the live schema before save

### `GET /api/core/document/{documentType}/client-script`

Alias:

- `GET /api/core/doctype/{documentType}/client-script`

Purpose:

- fetch only the detached client script for a document

Response shape:

```json
{
  "script": "frappe.ui.form.on('Inspection', {});",
  "enabled": true,
  "version": "1",
  "metadata": null
}
```

Frontend usage:

- builder mode can use this endpoint when only script editing is needed
- document render mode can pass the script into Vant as an injectable runtime script

## Generic Document CRUD Endpoints

### `GET /api/document/{documentType}`

Alias:

- `GET /api/resource/{documentType}`

Purpose:

- list documents for one type

Query params:

- `limit`
- `offset`
- `filters`

Important caveat:

- `filters` exists on the controller contract, but the current server implementation does not yet parse it and effectively ignores it in this layer

### `GET /api/document/{documentType}/{key}`

Purpose:

- fetch a single document

Important behavior:

- the backend service supports lookup by document `name` or UUID `id`
- the path variable is named `{key}` here conceptually, even though controller source uses `{name}`

### `POST /api/document/{documentType}`

Purpose:

- create a document

Body:

- a flat JSON object matching the document fieldnames

### `PUT /api/document/{documentType}/{key}`

Purpose:

- update a document

### `DELETE /api/document/{documentType}/{key}`

Purpose:

- delete a document

### `POST /api/document/{documentType}/{key}/method/{method}`

Purpose:

- invoke a whitelisted backend document/service method

Important caveat:

- only methods explicitly annotated and exposed by backend service logic should be called this way

## Current Document Payload Shape

The server currently returns a unified document map built from:

- system fields
- authored physical fields
- authored JSONB-backed fields
- child table lists when they are present on the document instance

The current payload builder is:

- [DocumentService.java](/C:/Users/DEVELOPER/Documents/Personal/Personal/Projects/baobab/baobab-core/src/main/java/com/baobab/core/service/DocumentService.java:265)

Example `Task` response today:

```json
{
  "id": "11111111-1111-1111-1111-111111111111",
  "name": "TSK-2026-00001",
  "tenant_id": "tenant-alpha",
  "owner": "alice",
  "created_by": "alice",
  "created_at": "2026-06-09T10:15:30Z",
  "modified_by": "alice",
  "modified_at": "2026-06-09T10:15:30Z",
  "version": 0,
  "docstatus": 0,
  "subject": "Prepare collections report",
  "status": "Open",
  "priority": "High",
  "due_date": null,
  "project": "PRJ-2026-00001",
  "assigned_to": "manager@example.com",
  "description": "Use yesterday's branch figures",
  "completion_artifact_url": null,
  "sub_task_items": [
    {
      "id": "22222222-2222-2222-2222-222222222222",
      "name": "0f7a1234",
      "tenant_id": "tenant-alpha",
      "owner": "alice",
      "created_by": null,
      "created_at": "2026-06-09T10:15:30Z",
      "modified_by": null,
      "modified_at": "2026-06-09T10:15:30Z",
      "version": 0,
      "docstatus": 0,
      "title": "Confirm kickoff agenda",
      "status": "Todo",
      "due_date": null,
      "assigned_to": "alice",
      "notes": "Share agenda with stakeholders before kickoff."
    }
  ]
}
```

### Relation Notes

Current REST behavior for relations is:

- `link` fields are returned as the raw linked document key such as `"project": "PRJ-2026-00001"`
- `table` fields are returned as nested arrays of child document maps when the child list is hydrated

Important caveat:

- the current generic REST payload does not expose `projectDoc`, `taskDoc`, or other `...Doc` eager link objects yet
- frontend should treat link values as IDs/keys for now and fetch linked records separately when needed

## Error Contract

Errors are wrapped using:

- [BaobabApiExceptionHandler.java](/C:/Users/DEVELOPER/Documents/Personal/Personal/Projects/baobab/baobab-server/src/main/java/com/baobab/server/api/BaobabApiExceptionHandler.java:13)
- [BaobabErrorResponse.java](/C:/Users/DEVELOPER/Documents/Personal/Personal/Projects/baobab/baobab-server/src/main/java/com/baobab/server/api/BaobabErrorResponse.java:1)

Example error response:

```json
{
  "timestamp": "2026-06-09T11:00:00Z",
  "status": 400,
  "error": "Bad Request",
  "message": "Sub task titles must be unique within a task.",
  "path": "/api/document/Task/TSK-2026-00001",
  "code": "ERR-VAL-001"
}
```

Frontend should treat:

- `status` as the HTTP status code
- `message` as the user-facing summary candidate
- `code` as the stable machine-facing error key

## WebSocket / Realtime Contract

Transport:

- STOMP over WebSocket

Endpoint:

- `/baobab-ws`

Configuration source:

- [BaobabWebSocketConfiguration.java](/C:/Users/DEVELOPER/Documents/Personal/Personal/Projects/baobab/baobab-server/src/main/java/com/baobab/server/realtime/BaobabWebSocketConfiguration.java:9)

Broker destinations:

- `/topic`
- `/queue`

Application prefix:

- `/app`

User prefix:

- `/user`

Important caveat:

- there are currently no documented inbound `/app/...` message handlers in the server
- frontend should treat websocket as outbound event consumption for now, not command submission

### Subscribe Destinations

User notifications:

- subscribe to `/user/queue/notifications`

Tenant-scoped document stream:

- subscribe to `/topic/tenant/{tenantId}/documents`

Current destination constants:

- [BaobabConstants.java](/C:/Users/DEVELOPER/Documents/Personal/Personal/Projects/baobab/baobab-core/src/main/java/com/baobab/core/utils/BaobabConstants.java:80)
- [StompRealtimePublisher.java](/C:/Users/DEVELOPER/Documents/Personal/Personal/Projects/baobab/baobab-server/src/main/java/com/baobab/server/realtime/StompRealtimePublisher.java:16)

### Realtime Message Shape

Payload type:

- [RealtimeMessage.java](/C:/Users/DEVELOPER/Documents/Personal/Personal/Projects/baobab/baobab-core/src/main/java/com/baobab/core/realtime/RealtimeMessage.java:7)

Example:

```json
{
  "category": "task.completed",
  "title": "Task completed",
  "message": "Task Prepare collections report was completed.",
  "actionUrl": "/desk/task/TSK-2026-00001",
  "documentType": "Task",
  "documentName": "TSK-2026-00001",
  "createdAt": "2026-06-09T11:30:00Z",
  "payload": {
    "documentType": "Task",
    "name": "TSK-2026-00001",
    "id": "11111111-1111-1111-1111-111111111111",
    "project": "PRJ-2026-00001",
    "status": "Done"
  }
}
```

## Recommended Frontend Bootstrap

### 1. Create shared constants

Recommended constants:

- `API_BASE_URL`
- `WS_BASE_URL`
- `HEADER_TENANT`
- `HEADER_ACTOR`
- `HEADER_AUTHORIZATION`
- `SYSTEM_STATUS_PATH`
- `SYSTEM_APPS_PATH`
- `DOCUMENT_PATH`
- `DOCTYPE_SCHEMA_PATH`
- `DOCTYPE_AUTHORING_PATH`
- `DOCTYPE_CLIENT_SCRIPT_PATH`
- `USER_NOTIFICATIONS_DESTINATION`
- `TENANT_DOCUMENTS_DESTINATION_PREFIX`

### 2. Build one HTTP client wrapper

Responsibilities:

- inject `X-Baobab-Tenant`
- inject `X-Baobab-Actor`
- expose typed methods for system, schema, document CRUD, and whitelisted method calls
- normalize `BaobabErrorResponse`

Example TypeScript surface:

```ts
export interface BaobabErrorResponse {
  timestamp: string;
  status: number;
  error: string;
  message: string;
  path: string;
  code: string;
}

export interface RequestContext {
  tenantId: string;
  actor: string;
}

export class BaobabHttpClient {
  constructor(private http: HttpClient, private baseUrl: string) {}

  getSchema(documentType: string, ctx: RequestContext) {
    return this.http.get(`${this.baseUrl}/api/core/document/${documentType}/schema`, {
      headers: this.headers(ctx),
    });
  }

  getDocument(documentType: string, key: string, ctx: RequestContext) {
    return this.http.get(`${this.baseUrl}/api/document/${documentType}/${key}`, {
      headers: this.headers(ctx),
    });
  }

  listDocuments(documentType: string, ctx: RequestContext, limit = 20, offset = 0) {
    return this.http.get(`${this.baseUrl}/api/document/${documentType}`, {
      headers: this.headers(ctx),
      params: { limit, offset },
    });
  }

  saveDocument(documentType: string, key: string, payload: unknown, ctx: RequestContext) {
    return this.http.put(`${this.baseUrl}/api/document/${documentType}/${key}`, payload, {
      headers: this.headers(ctx),
    });
  }

  private headers(ctx: RequestContext) {
    return new HttpHeaders({
      "X-Baobab-Tenant": ctx.tenantId,
      "X-Baobab-Actor": ctx.actor,
    });
  }
}
```

### 3. Build one schema-aware form layer

Use schema endpoint output to drive:

- field labels
- required state
- field input types
- link pickers
- child-table grids

Add one separate authoring-aware layer for Vant:

- load full document authoring from `/authoring`
- pass `vant_schema` to `vf-renderer` in normal document mode
- pass `vant_schema` to `vf-builder` in dev mode
- pass detached `client_script` into Vant instead of coupling script edits to schema JSON
- compute helper export from the live schema before every authoring save

### 4. Build one websocket gateway

Recommended responsibilities:

- open websocket to `/baobab-ws`
- subscribe to `/user/queue/notifications`
- subscribe to `/topic/tenant/{tenantId}/documents`
- expose messages as observable/event stream to the rest of the app

Example TypeScript shape:

```ts
export interface RealtimeMessage<T = Record<string, unknown>> {
  category: string;
  title: string;
  message: string;
  actionUrl: string | null;
  documentType: string | null;
  documentName: string | null;
  createdAt: string;
  payload: T;
}
```

### 4.1 Expose one desk-side script bridge

The desk should mount a global `window.baobab` helper only while a Vant-backed document screen is active.

Purpose:

- allow detached client scripts to call safe desk helpers without importing Angular services directly
- keep the script bridge at the document-view boundary so the rest of the shell stays Vant-agnostic

Recommended runtime surface:

- `baobab.get_context()`
- `baobab.get_doc(documentType, name)`
- `baobab.get_list(documentType, limit, offset)`
- `baobab.get_form_runtime(documentType)`
- `baobab.get_meta(documentType)`
- `baobab.get_current_doc()`
- `baobab.msgprint(message, title?)`
- `baobab.notify(message, title?)`
- `baobab.confirm(message)`
- `baobab.set_route(documentType, name?)`
- `baobab.new_doc(documentType, builder?)`
- `baobab.today()`
- `baobab.now()`
- `baobab.format_date(value, pattern?)`

Important rule:

- this helper is a frontend desk bridge, not a backend contract by itself
- it should be implemented using the same typed HTTP client and router used by the Angular app
- it should be mounted before Vant render/builder execution and removed when the document view is destroyed

### 5. Treat links and tables differently

Frontend guidance:

- render `link` fields as a key plus lookup UX
- render `table` fields as nested row arrays
- do not assume `...Doc` nested objects are returned for links yet

## Current Caveats To Design Around

- `filters` query parsing is not fully wired in the generic controller layer yet
- eager link object payloads such as `projectDoc` are not yet part of the public REST contract
- websocket is currently outbound event streaming only
- authentication/session contract is still evolving; tenant and actor headers are the current must-send context values
- bundled/core documents now ship with raw classpath Vant authoring schemas under `baobab/authoring/*.document.json`
- newly created or edited desk authoring data still uses the runtime authoring store, so restart-safe persistence for user-authored document definitions still needs a durable backing store
- runtime `schema` and authoring `vant_schema` are intentionally different contracts; the frontend must not treat them as interchangeable

## Suggested Frontend Delivery Order

1. bootstrap constants and request-context storage
2. build system/status and app list calls
3. build schema client
4. build authoring client for `/authoring` and `/client-script`
5. build generic document CRUD client
6. build task/project proof-of-concept screens
7. add websocket notifications and tenant document stream handling

That order gives the frontend a stable path from runtime health check to dynamic CRUD to realtime UX.
