---
name: baobab-v1-persistence-tenancy
description: Use when implementing BaobabDB, query planning, document fetch/save morphing, tenant-safe caching, raw persistence escape hatches, or request-to-tenant execution wiring.
---

# Baobab Persistence and Tenancy

Protect tenant isolation first, then optimize.

Primary references:

- `/docs/impl/baobab-db-relations.md`
- `/docs/impl/db-relations-2.md`
- `/docs/gemini-jot/error-handling.md`

Non-negotiable rules:

1. Normal framework persistence flows through Baobab-owned boundaries.
2. Tenant identity must come from framework-managed request or execution context, never from payload data.
3. Document fetch morphing must work consistently for standard `BaobabDB` retrieval methods.
4. Physical columns and JSON payload fields must behave like one logical document to developers.
5. Cache keys, audit identity, and background execution must remain tenant-scoped.
6. Advanced raw access should be explicit and clearly marked as privileged/super-user behavior.

Performance rules:

- Prefer metadata-aware query planning over ad hoc SQL string building.
- Cache expensive, reusable framework lookups such as resource definitions, field partitions, and safe runtime descriptors.
- Use targeted fetch tiers when appropriate:
  - full document morph for business logic
  - map/list projection for fast views
  - single-value extraction for validations and lightweight checks
- Avoid repeated JSON parse/serialize work inside one request if the same payload has already been shaped.

Request-boundary rule:

- If persistence or cache behavior depends on tenant scope, make sure the boundary layer sets `TenantContext` before service code runs and clears it afterward.

Extensibility rule:

- Framework persistence defaults to PostgreSQL-style storage, but document persistence should remain decoupled enough for specialized overrides where a document is intentionally stored elsewhere.
