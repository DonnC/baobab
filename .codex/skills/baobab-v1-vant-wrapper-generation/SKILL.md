---
name: baobab-v1-vant-wrapper-generation
description: Use when interpreting Vant Flow document definitions into Baobab backend wrapper schemas, mapping Vant field types to Java types, deciding physical versus JSONB storage, or preparing template and migration inputs.
---

# Baobab Vant Wrapper Generation

Use this skill when the work sits between Vant-authored document schemas and Baobab backend generation.

Primary references:

- `/docs/CORE-CONCEPTS.md`
- `/docs/BRESOURCE-SCHEMA.md`
- `/docs/GENERATOR-TEMPLATES-AND-SCAFFOLDING.md`
- `/docs/MIGRATIONS.md`
- `/docs/TASK-POC-FLOW.md`

Core rules:

1. Keep the upstream Vant schema intact as the UI and authoring contract.
2. Put Baobab-specific interpretation in a middle wrapper schema rather than polluting the upstream Vant model.
3. Treat the wrapper schema as generation input for FreeMarker templates, typed private models, service scaffolds, and migration planning.
4. Skip UI-only Vant constructs from backend persistence artifacts unless there is an explicit backend meaning.
5. Be explicit about Java type mapping, storage strategy, and default propagation for every supported Vant field type.

Preferred sequence:

1. Inspect the current Vant field surface before adding mappings.
2. Add failing tests for new field-type interpretations first.
3. Map Vant field types into Baobab backend field semantics and Java types.
4. Record whether each field belongs in physical schema or JSONB payload.
5. Keep wrapper outputs stable and deterministic so template generation and Liquibase planning can reuse them safely.

For this repository:

- H2 in PostgreSQL mode is the executable persistence baseline.
- Table-like or rich composite fields should default toward JSONB until a stronger relational contract is introduced.
- `_Task` and future generated private document classes are framework-owned outputs of this interpretation path, not handwritten source of truth.
