# Web Pages, External Clients, and Exception Log

For independently developed Angular/other SPA portals mounted under a chosen host prefix, see [the portal guide](../docs/PORTALS.md). Portals are app-shipped browser bundles, not Web Page scripts or public document forms. Existing executable Web Page saves now require System Manager or Web Page Publisher as well as normal document write permission; app seeds no longer overwrite tenant edits on restart.

This page ties together three framework capabilities that now work as first-class runtime features:

- custom `WebPage` hosting
- external machine-client REST access
- persisted `ExceptionLog` debugging records

## `WebPage` end to end

`WebPage` is a framework document, not a loose static asset convention.

### What a `WebPage` stores

- `title`
- `module`
- `route_path`
- `enabled`
- `is_public`
- `template`
- `script`
- `styles`

### Runtime registration flow

1. A `WebPage` document is saved from the desk or seeded by an installed app.
2. The backend persists that document like any other framework record.
3. The backend resolves runtime page definitions through:
   - `GET /api/web-pages/resolve?path=/my/page`
   - `GET /api/web-pages/public/resolve?path=/my/page`
4. The Angular client catches non-desk routes and asks the backend to resolve the page definition.
5. The page template, styles, and script are rendered with the Baobab client API surface available to the page script.

### Public vs secured pages

- public pages can be resolved without authenticated desk access
- secured pages still require normal module or framework-document access
- because the page belongs to a module, its visibility still follows installed-app and role-permission rules

### App-shipped vs runtime-authored pages

In Baobab v1, a `WebPage` can come from either:

- a page definition seeded by an installed app
- a page authored or edited from the desk and saved to the runtime database

That means the current runtime is very good at:

- resolving live page definitions
- letting the desk edit them
- serving them immediately

But it does not yet automatically round-trip a desk-edited page back into an app source directory on disk.

## Real example: task operations overview

Baobab now seeds an example page for the task app:

- route: `/task/operations-overview`
- title: `Task Operations Overview`

The example script demonstrates:

- querying framework documents through the client runtime API
- computing operational totals
- rendering custom dashboard markup
- navigating back into the desk list views

That makes `WebPage` suitable for:

- dashboards
- app workspaces
- custom portals
- custom review screens
- public landing or self-service pages

Because there is no longer a separate stored `page_type`, these use cases are driven by the page's content and route intent rather than a hard framework page subtype.

## External machine-client REST access

Baobab supports machine-client authentication through the `User` document.

The developer user is seeded with example machine-client credentials for local verification:

- client id: `developer-client`
- client secret: `developer-secret`
- actor resolved: `developer@baobab.local`

All machine-client requests still use the same merged server-side roles and permissions as desk usage.

### Basic status check

```bash
curl -u developer-client:developer-secret \
  -H "X-Baobab-Tenant: tenant-alpha" \
  http://localhost:8080/api/system/status
```

### Create a Task

```bash
curl -u developer-client:developer-secret \
  -H "X-Baobab-Tenant: tenant-alpha" \
  -H "Content-Type: application/json" \
  -d '{
    "subject": "External API Task",
    "description": "Created by a machine client",
    "status": "Open",
    "priority": "Medium"
  }' \
  http://localhost:8080/api/document/Task
```

### List Tasks

```bash
curl -u developer-client:developer-secret \
  -H "X-Baobab-Tenant: tenant-alpha" \
  "http://localhost:8080/api/document/Task?limit=20&offset=0"
```

### Read one Task

```bash
curl -u developer-client:developer-secret \
  -H "X-Baobab-Tenant: tenant-alpha" \
  http://localhost:8080/api/document/Task/TSK-2026-00001
```

### Update a Task

```bash
curl -u developer-client:developer-secret \
  -X PUT \
  -H "X-Baobab-Tenant: tenant-alpha" \
  -H "Content-Type: application/json" \
  -d '{
    "subject": "External API Task",
    "description": "Updated externally",
    "status": "Closed",
    "priority": "High"
  }' \
  http://localhost:8080/api/document/Task/TSK-2026-00001
```

### Delete a Task

```bash
curl -u developer-client:developer-secret \
  -X DELETE \
  -H "X-Baobab-Tenant: tenant-alpha" \
  http://localhost:8080/api/document/Task/TSK-2026-00001
```

### Upload a file

Files can also be manipulated externally.

```bash
curl -u developer-client:developer-secret \
  -H "X-Baobab-Tenant: tenant-alpha" \
  -F "file=@demo-tech-spec.pdf" \
  -F "documentType=Project" \
  -F "documentId=2ad0b028-79f6-44a4-836e-fff965b5a59a" \
  -F "isPrivate=true" \
  http://localhost:8080/api/files/upload
```

This produces a `File` document row plus the underlying file storage entry.

## `ExceptionLog`

Baobab now includes a first-class core debugging document: `ExceptionLog`.

This is meant for:

- developer-visible runtime failures
- high-value operational incidents
- deliberate framework or app logging where a UI-visible record is useful

It is not meant to replace normal structured `slf4j` logging for every routine event.

### Core fields

- `title`
- `level`
- `source`
- `error_code`
- `exception_class`
- `message`
- `stack_trace`
- `snapshot`
- `request_method`
- `request_path`
- `request_details`
- `reference_doctype`
- `reference_id`

### Sensitive data handling

The exception logger masks sensitive keys such as:

- `authorization`
- `password`
- `secret`
- `token`

### Framework utility

Backend code can deliberately log UI-visible exception records through `BaobabExceptionLogger`.

Typical use:

```java
exceptionLogger.logException(
        "Task integration failed",
        "task.integration",
        exception,
        Map.of("document_type", "Task", "name", "TSK-2026-00001"),
        Map.of("operation", "external-sync"));
```

### Automatic API logging

Unhandled API exceptions now automatically write an `ExceptionLog` entry before returning the standard error response.

### Retention cleanup

Baobab also includes a default cleanup worker for old exception logs.

Current configuration lives in `baobab-server/src/main/resources/application.yml`:

```yaml
baobab:
  exceptions:
    retention-days: 14
    cleanup-interval-ms: 86400000
```

This keeps the document useful for debugging without letting it grow forever.
