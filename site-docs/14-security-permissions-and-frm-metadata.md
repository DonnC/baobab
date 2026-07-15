# Security, Permissions, and `frm.metadata`

This page documents the current Baobab v1 security model as it actually behaves today.

It should be read together with:

- [08-desk-vant-client-api.md](./08-desk-vant-client-api.md)
- [07-realtime-files-client-scripts.md](./07-realtime-files-client-scripts.md)
- [10-apps-migrations-runtime-workspace.md](./10-apps-migrations-runtime-workspace.md)

## What ships by default

On a fresh runtime bootstrap, Baobab ensures two default users exist per seeded tenant:

- `admin@baobab.local`
- `developer@baobab.local`

Default seeded tenants currently include:

- `default`
- `tenant-alpha`

Default roles currently include:

- `System Manager`
- `Developer`

The default developer user is meant for local desk authoring and framework development. It is not special forever. It can later be edited, reassigned, or deleted through normal document flows.

## Current enforcement layers

Baobab v1 currently enforces permissions in these places:

- request authentication via Spring Security
- request tenant and actor resolution via headers
- method-level authorization via `@PreAuthorize("hasPermission(...)")`
- generic document CRUD enforcement on `/api/document/**`
- authoring and client-script enforcement on `/api/core/document/**`
- runtime visibility filtering for apps and documents exposed to the desk

In practice this means the same permission model is used for:

- desk list and form access
- generic REST CRUD
- authoring fetch and save
- runtime form bundle access

## Permission model in v1

Baobab currently resolves permissions from the `RolePermission` core document.

The active v1 actions are:

- `access`
- `read`
- `create`
- `write`
- `delete`
- `design`

The model supports two scopes:

- module or app scope
- document scope

### Module permissions

Module permissions answer questions like:

- can this user see the `task` module at all
- can this user see the `loan-manager` module at all
- can this user use desk authoring flows inside this module

Current module flags are:

- `access`
- `design`

### Document permissions

Document permissions answer questions like:

- can this user read `Project`
- can this user create `Task`
- can this user edit `ClientScript`
- can this user open document builder for `Loan`

Current document flags are:

- `access`
- `read`
- `create`
- `write`
- `delete`
- `design`

## Important v1 rule: permissions are allow-based

Current v1 behavior is allow-based, not deny-based.

That means:

- a permission row grants capabilities
- absence of a permission means no access
- there is not yet a first-class explicit deny rule with deny precedence

The safe mental model is still:

- default deny unless a role grants something
- but current grants merge by union
- and there is no explicit `deny` row that overrides a previously granted role

### Real example: hide `loan-manager` from the developer user

If you do not want `developer@baobab.local` to access the `loan-manager` app, you should remove or avoid granting:

- the `RolePermission` row for module `loan-manager`
- and the `RolePermission` rows for `Loan` or any other document inside that module

Why both matter:

- module access controls whether the workspace can appear
- document access can still make a module visible if one of its documents is granted

So in v1, to fully hide a module from a role, do not leave any granted document permissions for documents inside that module.

## Important current caveat: the `Developer` role has an authoring bypass

Baobab v1 currently treats the built-in `Developer` role as having broad authoring access.

Today this means:

- if a user still has the `Developer` role
- `READ` and `DESIGN` checks are effectively allowed for framework documents that exist
- even when a normal `RolePermission` row would otherwise not grant them

So if you ask:

- can I let `developer@baobab.local` access `Version` but not read it

The honest current answer is:

- not while that user still carries the built-in `Developer` role

Why:

- list and form runtime endpoints are guarded by `READ`
- the generic permission model would let you model `access = true` and `read = false`
- but the current `Developer` authoring bypass upgrades effective `READ` and `DESIGN`

So today there are two different cases.

### Case 1: ordinary business role

For a non-developer role, if you want a document to be known but not readable:

- set module `access = true` if you want the parent module visible
- set document `has_access = true`
- leave document `has_read = false`

That means:

- the document can appear in runtime visibility calculations
- but `/api/document/{Document}` and `/api/core/document/{Document}/form-runtime` should still be forbidden

### Case 2: user still has the built-in `Developer` role

For a user who still has `Developer`:

- `has_access = true`
- `has_read = false`

does not reliably produce “visible but unreadable” behavior because the built-in developer bypass still grants effective `READ`.

If you truly want that user blocked from reading `Version`, the current v1-safe approach is:

- remove the `Developer` role from that user
- give them a custom builder role instead
- grant only the specific module and document permissions they should have

This is important enough that it should be treated as a documented v1 limitation, not hidden.

## Core documents and authoring

Core documents live in module `core`.

Examples:

- `User`
- `Role`
- `RolePermission`
- `ClientScript`
- `File`
- `Version`

Some core documents are framework-owned, but the desk can still expose editable ones when runtime policy allows it.

The important distinction is:

- normal users may have read access without design access
- builders and framework contributors may have `design` access

## `Role` and `RolePermission`

`Role` defines the named security group.

`RolePermission` attaches the actual grants.

`User` now supports both:

- one `primary_role`
- a table of `role_assignments` for additional roles

At runtime, Baobab merges permissions across all assigned roles.
The effective permission set is the union of all granted module and document capabilities from:

- the primary role
- every additional role row

Practical authoring guidance:

- use one `RolePermission` row for module visibility when needed
- use document-level rows for per-document actions
- prefer explicit document grants rather than assuming module access is enough

For example:

- give `task` module `access`
- give `Project` read and create
- give `Task` read, create, and write
- leave `Loan` ungranted

That produces:

- task workspace visible
- project and task usable
- loan-manager hidden if no granted loan-manager document remains

## What should visibly happen when a permission is toggled

Baobab now refreshes the desk workspace after security-sensitive saves and deletes, especially for:

- `RolePermission`
- `Role`
- `User`
- `WebPage`
- `InstalledApp`

So the expected visible effect is:

- remove `loan-manager` module and document grants from a role:
  - the workspace should stop showing `loan-manager`
  - `Loan` document routes should stop opening for that actor
- remove `read` from `Project`:
  - `Project` list and form requests should start returning forbidden responses
- remove `design` from a document:
  - builder or authoring flows should stop being available
- grant a module or document back:
  - the workspace should reflect it again after the same save-driven refresh

## Practical answer: `access` vs `read`

The current meaning is:

- `access`: the document is part of the user’s visible security surface
- `read`: the user may open list, record, schema runtime, and normal read APIs

So:

- `access = false`, `read = false`
  - fully hidden
- `access = true`, `read = false`
  - visible in theory, but not readable through normal record APIs
- `access = true`, `read = true`
  - normal readable document

Because `access` is also synthesized from any stronger document action, these also imply access:

- `create = true`
- `write = true`
- `delete = true`
- `design = true`

## `RolePermission` desk lookups

The `RolePermission` desk form uses Baobab-backed option endpoints so builders do not type module or document names manually.

Current lookup sources are:

- `GET /api/core/document/Module/options`
- `GET /api/core/document/Document/options`

These power the `Module` and `Document Type` Url-style lookup fields on the desk.

These special permission-authoring lookups intentionally return the full registered system surface so a role editor can grant access back to a module or document even if the current actor does not presently see it in the workspace.

That means:

- `Module` lookup returns all registered modules or apps
- `Document` lookup returns all registered framework and app documents

## Machine-client auth on `User`

`User` now also carries a machine-client auth model for external system clients.

Current fields are:

- `client_auth_enabled`
- `client_id`
- `client_label`
- `client_secret`
- `client_secret_hash`
- `client_secret_rotated_at`
- `client_last_used_at`

Behavior:

- `client_secret` is a transient write-only input from the desk or API
- Baobab stores only the hashed secret
- machine-client credentials authenticate as that user
- the resolved request still uses the same merged role and permission model as normal desk access

Supported request styles:

- `Authorization: Basic <base64(client_id:client_secret)>`
- `X-Baobab-Client-Id`
- `X-Baobab-Client-Secret`

This keeps external clients inside the same server-side RBAC rules as human users instead of creating a separate ad hoc integration permission model.

## `frm.metadata`

When the desk fetches a runtime descriptor from:

`GET /api/core/document/{documentType}/form-runtime`

Baobab includes a `runtime_metadata` object.

That object is mounted into Vant as:

`frm.metadata`

This is the stable bridge between server-side security context and client-side form behavior.

## Current `frm.metadata` shape

Typical shape:

```json
{
  "document_type": "Project",
  "document_name": "Project 2",
  "document_id": "2ad0b028-79f6-44a4-836e-fff965b5a59a",
  "module": "task",
  "tenant": {
    "id": "tenant-alpha"
  },
  "currentUser": {
    "actor": "developer@baobab.local",
    "email": "developer@baobab.local",
    "display_name": "Developer User",
    "enabled": true,
    "status": "Active",
    "roles": ["Developer", "Task Reviewer"],
    "primary_role": "Developer"
  },
  "permissions": {
    "modules": {
      "task": {
        "access": true,
        "design": true
      }
    },
    "documents": {
      "Project": {
        "access": true,
        "read": true,
        "create": true,
        "write": true,
        "delete": true,
        "design": true
      }
    }
  },
  "lifecycle": {
    "is_new": false,
    "readonly": false
  }
}
```

## What `frm.metadata` is for

`frm.metadata` is intended for client-side decisions such as:

- hiding fields
- toggling readonly behavior
- disabling sections
- restricting client-side actions
- changing form intro or messaging for different roles

It is not a replacement for server-side authorization.

Use it for presentation and interaction rules.

Keep hard enforcement on the backend.

Useful current security-oriented values inside `frm.metadata` are:

- `currentUser.roles`
- `currentUser.primary_role`
- `permissions.modules`
- `permissions.documents`
- `tenant.id`
- `lifecycle.is_new`
- `lifecycle.readonly`

There is also a nested Baobab convenience object:

- `frm.metadata.baobab`

That mirrors the same security and runtime context in a grouped shape for scripts that prefer a single framework namespace.

## Real-world `frm.metadata` examples

### 1. Hide a field for non-developers

```javascript
frm.on('refresh', (_value, frm) => {
  const roles = frm.metadata?.currentUser?.roles ?? [];
  if (!roles.includes('Developer')) {
    frm.set_df_property('sign_off', 'hidden', true);
  }
});
```

### 2. Lock a form when the user lacks write permission

```javascript
frm.on('refresh', (_value, frm) => {
  const canWrite = frm.metadata?.permissions?.documents?.Project?.write ?? false;
  if (!canWrite) {
    frm.set_readonly(true);
  }
});
```

### 3. Show a module-specific warning

```javascript
frm.on('refresh', (_value, frm) => {
  const canAccessLoans = frm.metadata?.permissions?.modules?.['loan-manager']?.access ?? false;
  if (!canAccessLoans) {
    frm.set_intro('Loan operations access is not enabled for this user.', 'orange');
  }
});
```

### 4. Read new-record state

```javascript
frm.on('refresh', (_value, frm) => {
  if (frm.is_new() || frm.metadata?.lifecycle?.is_new) {
    frm.set_intro('You are creating a new record.', 'blue');
  }
});
```

### 5. Respect readonly-after-save behavior

```javascript
frm.on('refresh', (_value, frm) => {
  if (frm.metadata?.lifecycle?.readonly) {
    frm.set_readonly(true);
  }
});
```

## Field-level security in v1

Field-level security is not yet a first-class server policy layer.

For now, the practical split is:

- module and document access are enforced on the server
- field visibility and field editability can be shaped with client scripts using `frm.metadata`

This is intentional for v1 because:

- server-side CRUD still stays protected
- desk behavior remains flexible
- advanced field security can evolve later without blocking current work

## What is not fully implemented yet

These are still future-facing or partial:

- explicit deny precedence
- owner-based record filtering
- docstatus-aware policy branching
- field-level enforcement on raw API responses
- richer workflow action permissions such as submit, cancel, amend, execute

The model is designed to grow into those, but v1 should be documented honestly as it stands today.

## Naming and security-adjacent runtime notes

When security or client scripts need stable readable names, current document naming supports:

- `UUID`
- `field:<fieldname>`
- `autoincrement`
- date and counter patterns like `DOC.{YYYY}-{MM}-{DD}-{###}`

Current notes:

- `autoincrement` resolves to a zero-padded numeric sequence using the same sequence engine as `{#####}`
- `field:<fieldname>` uses one source field directly
- pattern tokens support date parts and `#` sequences
- inline field tokens inside a pattern are supported, so values like `DOC.{customer_code}.{branch_code}-{###}` are valid when those field names resolve during naming

## Recommended v1 practice

For a clean permission setup:

1. give module access only where the user should see the workspace
2. grant document actions only for the exact documents the role should touch
3. use client scripts plus `frm.metadata` for field-level presentation rules
4. keep business-critical enforcement on the backend
5. treat missing permissions as denial

That matches Baobab's current architecture cleanly and keeps future security expansion possible without rewriting the desk contract.

## Short answer: can someone access `Version` but not read it

Yes for an ordinary custom role, no for the built-in developer role.

If the user is not carrying the built-in `Developer` role, the practical pair is:

- module `access = true` only if you want the parent module visible
- document `access = true`
- document `read = false`

That means:

- the document remains part of the granted surface
- normal list and record reads should still be blocked

If the user still has the built-in `Developer` role, the current v1 authoring bypass still grants effective `READ` and `DESIGN` on existing framework documents, so the safe answer is:

- remove `Developer`
- assign a normal custom role
- grant only the exact module and document actions you want
