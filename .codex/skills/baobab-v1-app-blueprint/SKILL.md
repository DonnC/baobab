---
name: baobab-v1-app-blueprint
description: Use when creating a new Baobab app, adding a new document to an app, or changing an app document from desk or backend code. Covers the installed-app blueprint, persisted metadata and authoring files, generated Java artifacts, Liquibase changes, and how startup replays app state and migrations in order.
---

# Baobab App Blueprint

Use this skill when the work touches an app module under `baobab-apps/`.

Current app blueprint:

1. App manifest lives at `src/main/resources/baobab-app.json`
2. Installed app order lives in `.baobab/installed-apps.json`
3. Document metadata lives at `src/main/resources/baobab/metadata/*.bresource.json`
4. Desk/Vant authoring lives at `src/main/resources/baobab/authoring/*.document.json`
5. Changelogs live at `src/main/resources/db/changelog/updates/*.xml`
6. Generated document and service Java files live under the app package

Current authoring-save behavior:

1. Desk authoring save must persist:
   - metadata JSON
   - authoring JSON
   - runtime schema sync
   - source generation where the app module is resolvable
2. This is handled by:
   - `BaobabDocTypeAuthoringService`
   - `WorkspaceBaobabDocumentBlueprintWriter`
   - `WorkspaceAppResourceLoader`

When adding or changing an app document:

1. Confirm the document `module` maps to an installed/configured app.
2. Persist metadata JSON and authoring JSON into that app.
3. Regenerate or preserve:
   - `_Document`
   - public `Document`
   - `DocumentService`
4. Generate a new Liquibase changelog instead of mutating old executed files.
5. Let startup replay changelogs by install order.
6. Verify the app still boots and the desk runtime schema loads.

Liquibase handling in the current framework:

1. Core/bootstrap schema sync runs on server startup.
2. Installed app changelogs run in `install_order` from `.baobab/installed-apps.json`.
3. New changes should create new changelog files; do not reorder existing executed files casually.
4. Shipping to another machine should preserve:
   - source metadata
   - source authoring
   - source changelogs
   - `.baobab/installed-apps.json`

Important current files:

- `baobab-server/src/main/java/com/baobab/server/authoring/BaobabDocTypeAuthoringService.java`
- `baobab-server/src/main/java/com/baobab/server/authoring/WorkspaceBaobabDocumentBlueprintWriter.java`
- `baobab-server/src/main/java/com/baobab/server/config/WorkspaceAppResourceLoader.java`
- `baobab-server/src/main/java/com/baobab/server/config/BaobabAppChangelogBootstrapper.java`
- `.baobab/installed-apps.json`

Do not:

- Generate only a Liquibase file and leave metadata/authoring behind
- Depend on process cwd for app state
- Assume in-memory authoring is enough

Definition of done:

1. The app contains metadata, authoring, and Java artifacts where expected.
2. Startup can rediscover the app from source plus installed-app state.
3. A document created from desk survives restart without disappearing from authoring.
