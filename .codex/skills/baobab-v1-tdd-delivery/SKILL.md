---
name: baobab-v1-tdd-delivery
description: Use when implementing or changing Java code in this repository. Covers test-first delivery, regression protection, server boot verification, and definition-of-done checks for Baobab backend work.
---

# Baobab TDD Delivery

Every meaningful Java change should be proved, not just explained.

Workflow:

1. Start with the smallest failing test that proves the desired behavior.
2. Implement the minimum production code to pass.
3. Refactor after the behavior is green.
4. Re-check metadata, tenant scope, caching, startup bootstrap, and ownership boundaries before stopping.

What to verify in this repository:

- document fetch/save morphing
- relation handling
- hook execution order and behavior
- tenant-safe request execution
- runtime schema prep on boot
- cache interactions where applicable
- API contracts used by the desk or CLI
- desk runtime bundle shape when `baobab-client` depends on fields such as `vant_schema` or detached `client_script`

Test preferences:

- Put tests in the owning module.
- Prefer focused integration tests for persistence and bootstrap behavior.
- Use controller tests only when the controller contract itself matters.
- If `mvnw.cmd` fails unexpectedly, inspect `JAVA_HOME` before assuming the code is at fault.

Definition of done:

- tests pass
- no stray string-literal contracts were added when a constant should own them
- new exceptions are Baobab-native where appropriate
- the change does not leave duplicate old/new code paths around unless explicitly required
- backend payload changes were cross-checked against `baobab-client` before closing the task
