---
name: baobab-v1-tdd-delivery
description: Use when implementing or changing any Java code in this repository. Trigger for test-first development, JUnit and Mockito usage, Testcontainers-backed persistence testing, delivery sequencing, and definition-of-done checks for Baobab backend work.
---

# Baobab TDD Delivery

Every meaningful change starts with tests.

Read:

- `/v1/agent-baobab-backend.md`
- `/docs/v1/agent-baobab-backend.md`
- `/docs/v1/AI-GUIDE.md`

Follow this sequence:

1. Write the smallest failing test for the next framework behavior.
2. Implement the minimum production code to pass.
3. Refactor only after the tests are green.
4. Re-check tenant, metadata, migration, and ownership implications before stopping.

Repository-specific expectations:

- Use Java 17.
- Use Maven multi-module structure.
- Prefer `application.yml`.
- Keep baseline tests in the module that owns the behavior.
- Use integration tests for persistence behavior once PostgreSQL/Testcontainers wiring is added.

Do not treat controller-only tests as sufficient when the real contract lives in lifecycle or persistence code.

