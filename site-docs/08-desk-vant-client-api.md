# Desk, Vant, and Client API Contracts

Baobab's backend does not try to own the whole frontend schema model.

Instead it follows a practical rule:

- persist valid authoring JSON for the desk
- extract the smaller backend contract it actually needs
- return runtime bundles that the client can render directly

## Main backend outputs for the desk

### Authoring payload

The persisted Vant-oriented form definition.

### Extracted schema

The backend-relevant contract used for:

- field definitions
- storage strategy
- naming
- relation generation
- runtime schema prep

### Runtime descriptor

The desk-ready bundle for a document view, typically including:

- metadata
- authoring schema
- optional client script
- runtime flags
- runtime metadata for the active user, tenant, and permission context

## Important rule

The backend should not create random synthetic schema formats when the desk expects valid authoring JSON.

That means if the desk fetches a document schema, it should receive:

- real persisted authoring JSON
- not just a server-only approximation

## Link fields

Desk presentation can show document names or labels.
Submission should send the stable selected document id.

That avoids fragile backend guesswork on save.

## `runtime_metadata` and `frm.metadata`

The runtime descriptor returned by:

`GET /api/core/document/{documentType}/form-runtime`

includes `runtime_metadata`.

That payload is passed into Vant as:

`frm.metadata`

The main current fields are:

- `currentUser`
- `tenant`
- `module`
- `document_type`
- `document_name`
- `document_id`
- `permissions.modules`
- `permissions.documents`
- `lifecycle.is_new`
- `lifecycle.readonly`

This is the primary way desk scripts can react to the current user and permission context without hardcoding frontend-only assumptions.

Example:

```javascript
frm.on('refresh', (_value, frm) => {
  const canWrite = frm.metadata?.permissions?.documents?.Project?.write ?? false;
  if (!canWrite) {
    frm.set_readonly(true);
  }
});
```

Another example:

```javascript
frm.on('refresh', (_value, frm) => {
  const roles = frm.metadata?.currentUser?.roles ?? [];
  if (!roles.includes('Developer')) {
    frm.set_df_property('sign_off', 'hidden', true);
  }
});
```

For the complete security-oriented contract and real-world use cases, see [14-security-permissions-and-frm-metadata.md](./14-security-permissions-and-frm-metadata.md).

## Tenancy headers

The current runtime contract is header-driven.

Important headers:

- `X-Baobab-Tenant`
- `X-Baobab-Actor`

If a request does not specify a tenant, the framework falls back to `default`.

In a production auth adapter, tenant resolution should normally happen in the auth boundary and not be hardcoded inside feature controllers.

## Whitelisted document methods

Baobab supports explicit service methods that can be invoked remotely for document-specific actions.

Endpoint shape:

`POST /api/document/{documentType}/{name}/method/{methodName}`

Rules:

- the service method must be annotated with `@BaobabMethod`
- the document is loaded first
- the method receives `(DocumentType document, Map<String, Object> args)`
- this is for explicit business actions, not raw arbitrary execution

Current example in the task app:

`POST /api/document/Project/{name}/method/activateFromDesk`

Example payload:

```json
{
  "actor": "developer@baobab.local",
  "comment": "Activation approved from desk"
}
```

Typical response:

```json
{
  "document_type": "Project",
  "name": "Collections Project",
  "status": "Active",
  "task_id": "4cbb5d70-4f0b-4b59-b6f5-88e0b4e59c44",
  "message": "Project activated successfully."
}
```

## Pagination

List-style APIs should be paginated where possible so the desk can scale without loading everything at once.

## Frontend integration points

Typical endpoints include:

- document CRUD
- metadata lookup
- authoring fetch and save
- client script fetch and save
- runtime form bundle
- link options and search endpoints
- WebSocket destinations for realtime updates

## Current runtime notes

Current local desk development is still header-driven.

That means:

- tenant is usually supplied with `X-Baobab-Tenant`
- actor is usually supplied with `X-Baobab-Actor`
- missing tenant falls back to `default`

The runtime metadata contract reflects the resolved user and tenant so client scripts can make informed UI decisions without inventing their own auth state.
