---
name: baobab-v1-document-foundation
description: Use when implementing or evolving Baobab's document-native kernel contracts such as Document, BaseDocument, generated private document classes, developer-owned public document classes, hook context, document repositories, and validation exception flow.
---

# Baobab Document Foundation

Use this skill when the work touches the reusable document spine that future app documents inherit.

Primary references:

- `/docs/CORE-CONCEPTS.md`
- `/docs/HOOK-SYSTEM.md`
- `/docs/GENERATOR-TEMPLATES-AND-SCAFFOLDING.md`
- `/docs/BRESOURCE-SCHEMA.md`
- `/docs/jot/local-1.md`
- `/docs/jot/dynamic.md`

Core rules:

1. Baobab is document-native, not a line-by-line copy of Frappe vocabulary.
2. Generated private classes such as `_Task` are framework-owned and may be regenerated.
3. Public classes such as `Task` are developer-owned extension points and must remain safe.
4. Prefer `OrgDocument` for normal tenant or organization scoped business documents, and keep `BaseDocument` as the lower-level framework contract.
5. Base document contracts should carry system fields, dynamic data behavior, and sync hooks, but not app-specific business rules.
6. Validation and lifecycle failures should have Baobab-native exception types.

Preferred sequence:

1. Confirm the metadata and generation implications first.
2. Add or update tests for the reusable document contract before adding app-specific examples.
3. Keep generated/private document classes typed and explicit.
4. Keep public document classes minimal unless handwritten logic is genuinely needed.
5. Let repositories stay document-oriented and metadata-aware by delegating to `BaobabDB`.
6. Keep hook execution explicit with a context object rather than hiding everything in thread-local state.
7. Keep generated document classes aligned with future FreeMarker template inputs so `_Document` regeneration stays deterministic.

For this repository:

- Preserve the current runtime while introducing document-native abstractions incrementally.
- Use H2 in PostgreSQL mode as the executable test baseline unless real PostgreSQL verification is explicitly available and healthy.
- Avoid hardcoding app defaults or app behavior in the core document lifecycle.
