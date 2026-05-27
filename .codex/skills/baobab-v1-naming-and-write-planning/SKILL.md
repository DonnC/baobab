---
name: baobab-v1-naming-and-write-planning
description: Use when implementing Baobab naming series, sequence storage, BaseService save preparation, BaobabDB insert planning, or the split between physical columns and JSONB additional_data. Trigger for business identifier generation, save orchestration prerequisites, and metadata-driven write planning in this repository.
---

# Baobab Naming and Write Planning

Use this skill when the work touches how a logical document becomes a persisted record.

Primary references:

- `/docs/ARCHITECTURE-V1.md`
- `/docs/BAOBAB-DB.md`
- `/docs/SERVICE-LIFECYCLE.md`
- `/docs/TASK-POC-FLOW.md`

Core rules:

1. Business `name` is distinct from UUID identity.
2. Naming belongs in the service lifecycle before persistence.
3. Write planning must be metadata-aware.
4. Physical fields and JSONB fields must be split deterministically.
5. The persistence plan should remain inspectable and testable before JDBC execution.

Preferred sequence:

1. Read the resource metadata.
2. Resolve the naming series for the active tenant and period.
3. Assign system fields such as UUID, tenant, owner, and audit timestamps.
4. Split dynamic payload data into physical columns and JSONB `additional_data`.
5. Produce an explicit insert or update plan before execution.

For this repository:

- Keep naming tokens simple and well-documented.
- Favor sequence scopes that naturally reset when the resolved period prefix changes.
- Keep `BaobabDB` explicit rather than magical.
- Cover naming and write-planning with unit tests first; add PostgreSQL/Testcontainers verification when Docker is healthy.

