---
name: baobab-v1-backend-architecture
description: Use when working on Baobab backend architecture, module boundaries, framework lifecycle orchestration, startup/bootstrap behavior, or deciding whether a change belongs in baobab-core, baobab-server, or an app module.
---

# Baobab Backend Architecture

Use this skill for framework-level Baobab backend work.

Read current code first when relevant, then use docs as supporting context:

- `/baobab-core/src/main/java/`
- `/baobab-server/src/main/java/`
- `/baobab-client/src/app/`
- `/docs/core-docs/`
- `/docs/impl/`
- `/docs/gemini-jot/`

Prefer these newer Baobab repo skills for specialized work:

- `baobab-v1-core-document-blueprint`
- `baobab-v1-app-blueprint`
- `baobab-v1-hooks-desk-and-vant`

Architecture rules for this repository:

1. Prefer `document` wording over `doctype` in all new code, docs, APIs, and comments. Only keep legacy aliases where the runtime already exposes them intentionally.
2. Keep metadata as the source of truth. Generated classes, runtime schema, relation wiring, and fetch behavior must derive from metadata, not handwritten duplication.
3. Put reusable contracts and execution rules in `baobab-core`.
4. Put Spring hosting, REST/WebSocket exposure, request filters, and bootstrap wiring in `baobab-server`.
5. Put business examples and app-specific logic in app modules under `baobab-apps/`.
6. Startup must be authoritative. A server boot should wire registries, schema prep, relation DDL, and other framework-managed setup every time.
7. Optimize for predictable runtime behavior, not hidden magic.

Senior-level implementation guidance:

- Prefer constants over repeated string literals when the value is part of a contract, field name, cache region, metric key, header, destination, or system resource name.
- Push shared request execution concerns to the boundary layer. Tenant context, actor identity, and security setup should happen once in filters/config, not repeated per controller.
- Treat expensive calls as suspects. Repeated metadata lookups, schema recalculation, JSON parsing, reflection, and list-query planning should be cached or centralized when safe.
- Keep advanced escape hatches explicit. Raw SQL, raw database views, or super-user APIs should be clearly separated from the safe default framework path.
- Prefer Baobab-native exceptions over generic Java exceptions for business, validation, security, configuration, and persistence failure paths.
- For desk-facing contracts, inspect `baobab-client/src/app` before changing backend payloads; frontend transport models are part of the architecture boundary.
- When Vant-authored schema exists, the backend should usually persist and return it as JSON, extracting only the smaller backend-relevant contract it needs.

When changing architecture:

1. Confirm the owning module.
2. Confirm metadata and bootstrap implications.
3. Confirm tenant-safety and cache-safety.
4. Add or update tests before finishing.
5. Verify the server still boots and self-prepares correctly.

Repo-specific gotchas:

- `mvnw.cmd` may fail if `JAVA_HOME` is malformed in the shell. Normalize it in-session before assuming the build is broken.
- H2 in PostgreSQL mode is the executable baseline here, but write code that remains PostgreSQL-shaped.
