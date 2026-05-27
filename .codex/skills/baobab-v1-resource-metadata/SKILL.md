---
name: baobab-v1-resource-metadata
description: Use when defining or changing Baobab modules, BResource schemas, metadata registries, field storage strategy, or Task proof-of-concept metadata. Trigger for authored metadata design, JSON schema files, module manifests, and metadata loading behavior in this repository.
---

# Baobab Resource Metadata

Treat authored metadata as the source of truth.

Use these references:

- `/docs/BRESOURCE-SCHEMA.md`
- `/docs/MODULE-SCHEMA.md`
- `/docs/CORE-CONCEPTS.md`
- `/docs/TASK-POC-FLOW.md`

Mandatory rules:

1. Keep module metadata and resource metadata separate.
2. Be explicit about physical versus JSONB field storage.
3. Prefer stable field identifiers for rename-safe evolution.
4. Let generated/runtime artifacts derive from metadata, not the other way around.

In this repo:

- Place app manifests in `src/main/resources/baobab-app.json`.
- Place resource metadata in `src/main/resources/baobab/metadata/*.bresource.json`.
- Keep Task as the first end-to-end proof resource.
