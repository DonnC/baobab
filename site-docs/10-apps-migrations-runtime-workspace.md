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

## First-class `WebPage` documents

Baobab now also has a framework `WebPage` document contract.

This is the authored source of truth for custom framework pages that belong to an app or module.

At the document level, `WebPage` carries:

- `module`
- `route_path`
- `page_type`
- `enabled`
- `is_public`
- `component_name`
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
