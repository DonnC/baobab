---
name: baobab-v1-document-foundation
description: Use when implementing or evolving Baobab document contracts, generated private document classes, public document extension points, hook context, document listeners, relation handling, or validation/exception flow.
---

# Baobab Document Foundation

Use this skill when the work touches the document spine.

Primary references:

- `/docs/impl/dynamic-class-gen.md`
- `/docs/impl/baobab-db-relations.md`
- `/docs/impl/db-relations-2.md`
- `/docs/hooks-101.md`
- `/docs/code-samples/hook-management.md`

Core rules:

1. Baobab documents are unified developer-facing objects, but persistence still splits physical fields from JSON payload fields.
2. Generated private classes such as `_Task` are framework-owned outputs. Do not place business logic there.
3. Public classes such as `Task` are developer-owned extension points. Keep them minimal unless real domain behavior is needed.
4. Link and table fields must work end to end through metadata, generation, schema prep, hydration, and save planning.
5. Relation joins must use document identity, not mutable business naming.
6. Keep document hooks explicit through `HookContext`, annotated hooks, and `BaobabDocumentListener`.
7. Use Baobab-native exception types for validation and lifecycle failures.

Generation and relation expectations:

- Generated relation types must reflect metadata exactly.
- Link fields should import or otherwise resolve the referenced document type cleanly.
- Table fields should model child-document collections without forcing developers to hand-maintain plumbing the engine can derive.
- JSONB-only fields must stay JSONB-only. Do not accidentally materialize them as physical columns.

Hook expectations:

- Sync hooks may block lifecycle progression and surface managed exceptions.
- Async hooks are fire-and-forget and must not stall the main lifecycle.
- `BaobabDocumentListener<T>` is the organized listener path for heavy/core documents where scattered methods would become chaotic.
- Hook context should be the shared medium for downstream lifecycle state, not thread-local guessing.

Working sequence:

1. Read metadata and relation docs first.
2. Add or update tests for the reusable document behavior.
3. Implement in core, not in app examples first.
4. Regenerate or realign generated outputs only after the engine behavior is correct.
5. Verify fetch/save morphing, relation hydration, and hook dispatch together.
