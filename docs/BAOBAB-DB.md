# BaobabDB

This document defines the intended role of `BaobabDB` in the Baobab framework.

Your jot already points in the right direction: `BaobabDB` is not just a helper around `JdbcTemplate`. It is one of the most important architectural boundaries in the whole platform.

## 1. Why BaobabDB Exists

Baobab needs a persistence layer that is better aligned with its architecture than a conventional JPA-first model.

The reasons are straightforward:

- Baobab is metadata-driven,
- Baobab uses hybrid storage with physical columns plus JSONB,
- Baobab requires strict tenant isolation,
- and Baobab needs a controlled but powerful SQL escape hatch.

That makes a framework-owned persistence gateway a very strong design choice.

## 2. Core Role

`BaobabDB` should be the central data gateway used by the framework runtime.

Its responsibilities should include:

- tenant-aware query execution,
- document persistence,
- hybrid field mapping,
- JSONB query support,
- safe list and lookup operations,
- and controlled raw SQL execution for advanced cases.

The key principle is:

> Application code should not have to reinvent persistence rules that the framework can enforce centrally.

## 3. Why JdbcTemplate Fits

Using `JdbcTemplate` as the base is a sensible direction for Baobab.

It gives:

- explicit SQL control,
- good performance characteristics,
- straightforward PostgreSQL integration,
- and fewer mismatches than trying to force JSONB-heavy behavior through a more ORM-shaped abstraction.

This does not mean JPA is bad in general. It means Baobab has specialized needs that justify a different center of gravity.

## 4. Tenant Safety as a Non-Negotiable Rule

The most important promise of `BaobabDB` is tenant safety.

Every operation should execute within the active `TenantContext`, and the persistence layer should enforce tenant scoping as a default framework behavior.

That means:

- lookups are tenant-scoped,
- list queries are tenant-scoped,
- updates are tenant-scoped,
- deletes and archives are tenant-scoped,
- and cache keys must also be tenant-scoped.

This is one of the strongest reasons to centralize persistence here.

## 5. Hybrid Storage Support

Baobab uses a hybrid model:

- physical columns for important system and business fields,
- `additional_data` JSONB for flexible or lower-risk fields.

`BaobabDB` should make this feel like one coherent document model even though the underlying storage is mixed.

That means it should be able to:

- read physical columns,
- read JSONB-backed fields,
- hydrate the logical document view,
- write updates back to both storage areas correctly,
- and preserve consistency with metadata-defined field storage rules.

This is one of its most valuable jobs.

## 6. Document-Oriented Convenience Methods

The `getDoc` and `getList` idea is strong and very aligned with the framework's ergonomics.

BaobabDB should likely provide higher-level convenience methods such as:

- `getDoc`
- `getList`
- `save`
- `archiveDoc`
- `exists`
- `count`
- maybe `getValue` and `setValue` later

These methods make the framework feel document-oriented rather than table-oriented, which is important for the developer experience.

## 7. Mapping Strategy

The older jot suggested reading JSON into a typed Java object with Jackson. That is a good direction, but I would phrase the strategy slightly more generally.

`BaobabDB` should support a mapping pipeline that:

- reads relational columns,
- reads JSONB-backed data,
- merges them into a logical resource representation,
- and materializes that representation into the requested Java type.

Jackson is a sensible tool for part of this, especially when dealing with JSONB payloads and generated model classes.

The point is less "Jackson everywhere" and more "typed hydration from a hybrid document store."

## 8. Relationship to Metadata

`BaobabDB` should not guess storage behavior blindly.

It should use resource metadata to understand:

- which table to query,
- which fields are physical,
- which fields are JSONB-backed,
- which fields are indexed,
- and how a document should be materialized.

This is a key refinement:

BaobabDB is not just SQL plus tenant filters. It is metadata-aware persistence.

## 9. Save Behavior

The `save` method in your jot is one of the most important conceptual methods in the whole architecture.

`BaseService` should govern lifecycle, but `BaobabDB.save()` should govern persistence execution.

Its role should likely include:

- deciding whether the operation is insert or update,
- writing physical columns,
- writing JSONB-backed field data,
- injecting tenant identity where required,
- respecting audit and timestamp conventions,
- and returning a consistent persisted resource.

In other words:

- `BaseService` decides when and why a document is saved,
- `BaobabDB` decides how it is persisted correctly.

That is a good boundary.

## 10. JSONB Query Support

This is where `BaobabDB` really becomes distinctive.

Because Baobab supports dynamic fields and hybrid storage, the framework needs first-class support for PostgreSQL JSONB operators such as:

- `->>`
- `@>`
- path extraction and containment queries

This is difficult to model elegantly in many ORM abstractions, which is one reason the explicit SQL approach makes sense here.

BaobabDB should make JSONB querying feel like a supported framework feature rather than a hack developers improvise individually.

## 11. The Raw SQL Escape Hatch

Your "super mode" idea is useful and should remain part of the design.

Some real enterprise use cases need:

- reporting joins,
- cross-module aggregations,
- JSONB flattening,
- custom widgets,
- and ad hoc operational queries.

Baobab should not fight that reality.

So yes, a raw SQL escape hatch belongs in the framework.

## 12. Refinement: Safe Raw SQL Is Hard

This is the biggest place where I want to refine the jot.

The idea of parsing arbitrary SQL and injecting tenant filters automatically is attractive, but it can become fragile if we over-promise it.

Recommended direction:

- support a controlled raw SQL path,
- define which query patterns are safely tenant-rewritable,
- prefer framework query builders or helper APIs for common cases,
- and fail closed for queries that cannot be safely tenant-scoped.

In other words:

`BaobabDB.sql()` is powerful, but it should not pretend that every arbitrary SQL statement can be rewritten perfectly and safely.

That would be too risky.

## 13. Recommended Raw SQL Safety Model

A practical Baobab model would be:

- tenant-aware helpers for common query types,
- constrained raw SQL for trusted internal use,
- explicit tenant requirements for administrative or cross-tenant operations,
- and a clear distinction between allowed and privileged query modes.

Possible modes:

- normal tenant-scoped query mode,
- privileged admin query mode,
- internal maintenance mode.

This is more believable and safer than one magical `injectTenantFilter()` promise for every case.

## 14. Caching

Your tenant-aware caching idea is excellent and absolutely fits Baobab.

If `BaobabDB` participates in caching, cache identity must include:

- tenant,
- resource type,
- and document identity or query signature.

That avoids one of the worst multi-tenant failure modes: cross-tenant cache leakage.

Caching should remain an optimization, not a source of truth, but a well-designed cache layer could make document lookup and metadata-heavy operations significantly faster.

## 15. Relationship to BaseService

This relationship is important enough to say plainly:

- `BaseService` owns lifecycle orchestration,
- `BaobabDB` owns persistence execution.

That means custom services should generally not bypass `BaobabDB`, and `BaobabDB` should generally not absorb business lifecycle concerns that belong in `BaseService`.

The separation is healthy.

## 16. Relationship to Audit and Migrations

BaobabDB also connects to two other framework pillars.

### Audit

Audit services may use `BaobabDB` to persist audit entries and fetch document state safely.

### Migrations

Data patches and migration helpers may use `BaobabDB` so they remain consistent with tenant conventions and framework persistence rules.

This makes `BaobabDB` not only a runtime data gateway, but also a supporting infrastructure layer for other core services.

## 17. V1 Scope for BaobabDB

For v1, I would keep the scope focused but strong.

BaobabDB v1 should prove:

- tenant-aware `getDoc`,
- tenant-aware `getList`,
- tenant-aware `save`,
- support for physical plus JSONB-backed fields,
- limited but real JSONB filter support,
- and a carefully constrained raw SQL path.

That is enough to validate the design without taking on every advanced reporting scenario immediately.

## 18. Key Refinements Over the Original Jot

The original note was very strong. The refinements I would keep are:

- treat `BaobabDB` as a metadata-aware persistence gateway, not only a thin SQL helper,
- keep tenant enforcement as a framework guarantee,
- preserve the raw SQL escape hatch but constrain its safety model honestly,
- keep cache keys tenant-aware,
- and maintain a clean boundary between service lifecycle and persistence execution.

These refinements make the same core idea more believable and more robust.

## 19. Best Summary

The right mental model is:

`BaobabDB` is the framework's superpowered persistence gateway.

It gives Baobab:

- explicit SQL control,
- JSONB fluency,
- tenant-safe execution,
- document-oriented convenience methods,
- and a disciplined escape hatch for advanced queries.

If `BaseService` is the runtime heart of Baobab, `BaobabDB` is very close to its data backbone.
