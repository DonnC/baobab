# Baobab AI Skills

These skill files define the default implementation playbooks for Baobab v1.

They are intentionally narrow. Baobab does not need a vague general-purpose AI prompt set. It needs a small number of sharp, architecture-aligned skills that keep implementation disciplined.

## Skill List

1. [`01-tdd-and-delivery.md`](./01-tdd-and-delivery.md)
2. [`02-module-and-metadata-design.md`](./02-module-and-metadata-design.md)
3. [`03-kernel-and-resource-lifecycle.md`](./03-kernel-and-resource-lifecycle.md)
4. [`04-persistence-and-tenant-safety.md`](./04-persistence-and-tenant-safety.md)
5. [`05-generation-and-migration-planning.md`](./05-generation-and-migration-planning.md)
6. [`06-security-permissions-and-execution-context.md`](./06-security-permissions-and-execution-context.md)
7. [`07-task-poc-execution.md`](./07-task-poc-execution.md)

## Usage Model

Use these skills together, not in isolation:

- Start with TDD and delivery discipline.
- Use metadata and module design before writing framework code.
- Use the kernel and lifecycle skill when building runtime behavior.
- Use the persistence skill for anything that touches PostgreSQL, JSONB, or tenant filtering.
- Use the generation and migration skill whenever metadata changes imply source or schema changes.
- Use the security skill for request entry, RBAC, API keys, system execution, or background work.
- Use the Task POC skill to validate end-to-end framework coherence.

## Priority

If two skills seem to disagree:

1. `01-tdd-and-delivery.md`
2. `04-persistence-and-tenant-safety.md`
3. `06-security-permissions-and-execution-context.md`
4. the rest

This ordering exists because unsafe data access and untested framework behavior are the highest risks in Baobab.
