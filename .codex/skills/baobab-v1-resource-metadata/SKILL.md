---
name: baobab-v1-resource-metadata
description: Use when defining or changing Baobab document metadata, module manifests, field storage strategy, relation declarations, generated schema inputs, or persisted authoring metadata such as client scripts.
---

# Baobab Document Metadata

Treat authored metadata as the source of truth.

Primary references:

- `/docs/impl/dynamic-class-gen.md`
- `/docs/impl/baobab-db-relations.md`
- `/docs/impl/db-relations-2.md`

Metadata rules:

1. Prefer `document` terminology in authored metadata and surrounding code.
2. Be explicit about storage strategy for every field.
3. Use stable field identifiers so rename-safe evolution remains possible.
4. Let runtime schema, relation DDL, generated private classes, and morph behavior derive from metadata.
5. Distinguish clearly between normal business documents and framework-owned system documents.
6. Keep backend-owned metadata minimal when a frontend-authored Vant schema already captures the richer UI model.

Relation rules:

- Link fields declare typed references.
- Table fields declare child-document collections.
- Parent-child relation metadata must be strong enough for schema prep, fetch hydration, and save splitting.
- Relation persistence should anchor on immutable document identity.

Client authoring guidance:

- Persist backend authoring artifacts that the desk will need later, such as raw `vant_schema`, extracted backend schema, and detached client scripts.
- If a frontend/editor contract depends on a backend runtime bundle, model it explicitly instead of hiding it in ad hoc JSON.
- Do not mirror the full Vant `DocumentDefinition` into many Java model classes unless the backend truly executes against those properties.

Repo layout:

- Module manifests live in `src/main/resources/baobab-app.json`.
- Document metadata lives in `src/main/resources/baobab/metadata/*.bresource.json`.
