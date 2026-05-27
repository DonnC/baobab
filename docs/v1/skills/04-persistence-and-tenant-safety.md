# Skill 04: Persistence and Tenant Safety

## Use This Skill When

Use this skill for any work involving:

- `BaobabDB`
- `JdbcTemplate`
- SQL rewrite or interception
- JSONB field handling
- list filters
- document save behavior
- caching keyed by tenant

## Objective

Make `BaobabDB` the trusted persistence gateway that enforces tenant safety and hybrid storage rules by default.

## Inputs

- resource metadata
- table identity
- field storage map
- query shape
- execution context

## Hard Rules

- All normal framework persistence goes through `BaobabDB`.
- Tenant scoping must be automatic, not caller-dependent.
- Do not trust caller-supplied tenant IDs for normal persistence.
- Physical and JSONB fields must be hydrated into one logical document view.
- Raw SQL support must fail closed when tenant-safe rewriting cannot be guaranteed.

## Workflow

1. Resolve the resource metadata and storage map.
2. Determine whether the operation is read, list, insert, update, or archive.
3. Build or validate tenant-safe SQL.
4. Map physical fields and JSONB fields into one logical resource representation.
5. Execute through `JdbcTemplate`.
6. Verify cache and audit implications remain tenant-aware.

## Required v1 Capabilities

- tenant-aware `getDoc`
- tenant-aware `getList`
- tenant-aware `save`
- hybrid physical plus JSONB hydration
- constrained raw SQL path

## Safety Notes

- A magical promise to rewrite every arbitrary SQL statement safely is not credible.
- Common paths should use framework helpers.
- Privileged or cross-tenant operations must be explicit and rare.

## Anti-Patterns

- direct ad hoc JDBC usage in business modules for normal CRUD
- hidden tenant bypasses
- cache keys without tenant identity
- treating JSONB as an unstructured dumping ground

## Done Criteria

This skill is complete when the persistence path is:

- metadata-aware
- tenant-safe
- hybrid-storage correct
- backed by tests that prove actual SQL behavior

