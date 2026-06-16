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

## Important rule

The backend should not create random synthetic schema formats when the desk expects valid authoring JSON.

That means if the desk fetches a document schema, it should receive:

- real persisted authoring JSON
- not just a server-only approximation

## Link fields

Desk presentation can show document names or labels.
Submission should send the stable selected document id.

That avoids fragile backend guesswork on save.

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
