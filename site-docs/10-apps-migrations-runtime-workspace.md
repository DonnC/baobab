# Apps, Migrations, and Runtime Workspace

This is one of the most important Baobab operational concepts.

## Source workspace vs runtime workspace

Baobab supports both:

- source-style workspace layout
- deployed runtime workspace layout

## Runtime discovery model

The server should not hardcode app modules.
It should discover installed apps from the workspace.

Typical runtime ingredients:

- `.baobab/installed-apps.json`
- `baobab-apps/<app>/baobab-app.json`
- `baobab-apps/<app>/baobab/metadata/`
- `baobab-apps/<app>/baobab/authoring/`
- `baobab-apps/<app>/db/changelog/updates/`
- compiled classes or jars for the app

## Startup order

```mermaid
flowchart TD
    A["Server starts"] --> B["Locate workspace"]
    B --> C["Read installed app state"]
    C --> D["Load core metadata"]
    D --> E["Load app metadata"]
    E --> F["Register app Spring components"]
    F --> G["Run app changelogs"]
    G --> H["Prepare runtime schema from metadata"]
    H --> I["Serve APIs and desk runtime"]
```

## Migration ordering

Ordering matters.

Baobab preserves migration sequencing through:

- persisted changelog files
- installed app state
- startup replay order

This is why the true workspace state matters when shipping between machines.

## Builder edits and runtime generation

When a document is edited from the desk, the full expected output is:

- updated authoring schema
- updated extracted metadata
- generated Java artifacts where applicable
- generated or synchronized Liquibase changelog

Not just a changelog in isolation.

## Packaging model

When shipping an app to another server:

1. package the app
2. install it into the runtime workspace
3. register it in installed app state
4. restart the server
5. let startup apply changelogs and runtime preparation

## Tenants are Baobab's current equivalent of Frappe sites

The closest Baobab concept to a Frappe site is the tenant.

Today the important split is:

- apps are installed into the shared Baobab runtime workspace
- tenant-scoped documents keep different business data per tenant
- the active tenant is selected by request context and request headers

So if you have:

- tenant `default`
- tenant `tenant-alpha`

the same installed app code can serve both, while tenant-scoped rows stay isolated.

### What the active tenant means today

The active tenant is the tenant id carried into the request context, typically through:

- desk request context
- `X-Baobab-Tenant` on REST calls
- the same tenant resolution used by realtime and generic document APIs

This means two users can work against the same server but different tenants as long as their requests resolve different tenant ids.

### What a tenant is not

A tenant is not currently:

- a separate code checkout
- a separate app install directory per tenant
- a hostname-driven site by default

So Baobab v1 already has data isolation semantics, but it does not yet have the full first-class "site operations" UX that Frappe exposes from its CLI.

### Recommended future direction

The natural CLI and deployment direction is:

- `baobab tenant create`
- `baobab tenant list`
- `baobab tenant use`
- `baobab tenant install-app`

and optionally later:

- subdomain routing like `<tenant>.<host>`
- or explicit base-path routing per tenant

That would make the current tenant model feel much closer to Frappe sites without changing the core multi-tenant document engine.

## First-class `WebPage` documents

Baobab now also has a framework `WebPage` document contract.

This is the authored source of truth for custom framework pages that belong to an app or module.

At the document level, `WebPage` carries:

- `title`
- `module`
- `route_path`
- `enabled`
- `is_public`
- `template`
- `script`
- `styles`

This means a packaged app can ship not only:

- document metadata
- desk authoring schemas
- migrations

but also framework page definitions as installable runtime assets.

The current implementation establishes `WebPage` as a first-class framework document and persistence contract so the runtime can grow into seamless route registration and hosted custom Angular pages without inventing a second parallel storage model later.

## Runtime route registration flow

The runtime path is now concrete rather than hypothetical.

### Authoring to runtime flow

1. A developer creates or edits a `WebPage` document inside the desk.
2. The `WebPage` row is persisted like any other framework document.
3. Installed apps can also seed `WebPage` rows during bootstrap.
4. The backend exposes page resolution through:
   - `GET /api/web-pages/resolve?path=/some/path`
   - `GET /api/web-pages/public/resolve?path=/some/path`
5. The Angular client catches non-desk routes and resolves them through that API.
6. The resolved page template, styles, and script are rendered using the same Baobab client API surface as the desk.

### App-shipped pages vs runtime-authored pages

There are currently two practical sources of `WebPage` runtime rows:

- seeded pages that an installed app contributes during bootstrap
- pages authored or edited from the desk and saved into the runtime database

Today this means:

- an app can ship its initial page definitions with the app
- desk edits affect the runtime record immediately
- desk-edited pages are not yet automatically written back into the app source tree on disk

So for now, `WebPage` behaves more like installed metadata with runtime overrides than a full source-synced page authoring filesystem.

### Public vs secured pages

- public pages are resolved through `/api/web-pages/public/resolve`
- secured pages are resolved through `/api/web-pages/resolve`
- secured pages still respect module or framework-document access on the server

### What gets packaged with an installed app

Because `WebPage` is a normal framework document, an app can ship:

- the `WebPage` metadata and authoring contract
- the saved `WebPage` runtime rows
- the Angular-facing template, script, and styles
- the module binding that determines which installed app owns the page

This keeps custom pages inside the same install and bootstrap model as the rest of the framework instead of inventing a second plugin or static hosting system.

## What `InstalledAppEvent` is actually for

The document shown in the desk as App Events is the framework document `InstalledAppEvent`.

It is not a tenant business event stream.

It is a global framework audit log for installed-app lifecycle transitions such as:

- installed
- updated
- enabled
- disabled
- uninstalled
- reordered

Key traits:

- module: `core`
- tenant scoped: `false`
- intended audience: framework operators and contributors

You should think of it as "runtime app installation history" rather than "an app's domain event bus."
