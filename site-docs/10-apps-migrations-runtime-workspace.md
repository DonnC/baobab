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
