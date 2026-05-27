---
name: baobab-v1-persistence-tenancy
description: Use when implementing BaobabDB, JdbcTemplate-based persistence, query planning, tenant context enforcement, JSONB field handling, or tenant-safe background execution. Trigger for SQL design, hybrid storage behavior, cache scoping, and multi-tenant guardrails in this repository.
---

# Baobab Persistence and Tenancy

Protect tenant isolation first.

Primary references:

- `/docs/BAOBAB-DB.md`
- `/docs/SECURITY.md`
- `/docs/MIGRATIONS.md`
- `/docs/v1/AI-GUIDE.md`

Non-negotiable rules:

1. Normal framework persistence must flow through Baobab-owned boundaries.
2. Never trust tenant identity from request payloads.
3. Hybrid storage must feel like one logical document model.
4. Raw SQL support must be constrained and fail closed when safe tenant rewriting is not credible.
5. Cache and audit identity must remain tenant-scoped.

Implementation preference for this repo:

- Keep SQL explicit.
- Favor metadata-aware query planning over ad hoc string building.
- Use tests to prove physical plus JSONB behavior and tenant filtering.
