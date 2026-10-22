---
name: baobab-v1-core-document-blueprint
description: Use when adding, auditing, or changing Baobab core framework documents such as User, File, Comment, Version, ClientScript, Installed App, or other built-in system documents. Covers the full blueprint for a core document: metadata JSON, authoring/Vant schema, generated and developer-owned Java classes, service ownership, runtime immutability rules, and startup/schema expectations.
---

# Baobab Core Document Blueprint

Use the current codebase as the source of truth first. Treat older notes as secondary.

Current core-document rules:

1. A core document is identified by `module = "core"` in `BResourceDefinition`.
2. Core-document definitions are exposed with:
   - `core_document = true`
   - `authoring_editable = false`
3. Desk authoring for core documents is blocked in `BaobabMetadataController`.
4. Core document records may still be created by the engine where business flow requires it. The lock is about document blueprint mutation, not necessarily record creation.

Required blueprint for a mature core document:

1. Metadata JSON in `baobab-core/src/main/resources/baobab/metadata/<Document>.bresource.json`
2. Authoring JSON in `baobab-core/src/main/resources/baobab/authoring/<Document>.document.json` when the schema is intentionally curated
3. Generated/private and public Java document classes when the core document is code-owned
4. A service class when the document has framework business behavior beyond generic CRUD
5. Schema/migration coverage through startup schema sync and relation sync
6. Hook or audit wiring only where the framework actually needs behavior

Practical workflow for a new core document:

1. Add the metadata JSON first.
2. Decide whether authoring should be explicit JSON or synthesized from metadata.
3. Add or generate document classes if the core runtime needs typed behavior.
4. Add a typed service only if generic `DocumentService<BaobabDocument>` is not enough.
5. Verify startup creates or syncs the table and relations.
6. Verify the schema response includes `core_document` and `authoring_editable`.
7. Add tests for startup bootstrap and any special behavior.

Current source-of-truth files to inspect:

- `baobab-core/src/main/java/com/baobab/core/metadata/BResourceDefinition.java`
- `baobab-server/src/main/java/com/baobab/server/api/BaobabMetadataController.java`
- `baobab-server/src/main/java/com/baobab/server/config/BaobabAuthoringBootstrapper.java`
- `baobab-server/src/main/java/com/baobab/server/config/ClasspathMetadataLoader.java`
- `baobab-server/src/main/java/com/baobab/server/config/ClasspathAuthoringLoader.java`
- `baobab-core/src/main/resources/baobab/metadata/`

Do not:

- Treat desk authoring as the way to mutate core document blueprints
- Leave a core document with only a migration and no metadata blueprint
- Add duplicate old/new paths for the same core document contract

Definition of done:

1. Metadata exists and is consistent with runtime behavior.
2. Authoring behavior is intentional, not accidental.
3. Startup can bootstrap the document from source.
4. Tests prove the document can be loaded or bootstrapped correctly.
