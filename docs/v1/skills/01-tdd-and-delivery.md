# Skill 01: TDD and Delivery

## Use This Skill When

Use this skill for every implementation task in Baobab v1.

## Objective

Deliver framework behavior through strict TDD, with tests proving architecture rules rather than only happy-path outputs.

## Inputs

- the target feature or component
- the relevant architecture docs
- the affected module boundaries
- the tenant and metadata implications

## Hard Rules

- Write the failing test first.
- Do not implement production code before the first failing test exists.
- Prefer the smallest test that proves the next behavior.
- Cover both happy path and critical guardrails.
- For persistence behavior involving PostgreSQL or JSONB, prefer integration tests with Testcontainers.

## Workflow

1. Identify the architectural contract being introduced or changed.
2. Write the smallest failing test for that contract.
3. Implement the minimum code required to make the test pass.
4. Add the next failing test for the next behavior or guardrail.
5. Refactor only after the test set is green.
6. Verify naming, tenancy, metadata, and migration implications before calling the task done.

## What Good Tests Look Like in Baobab

Good tests prove framework guarantees such as:

- tenant filtering is automatic
- metadata is interpreted correctly
- generic services route correctly
- generated-versus-handwritten ownership is preserved
- risky migrations are blocked or classified properly
- hooks fire at the correct lifecycle points

## Anti-Patterns

- writing large implementation blocks before tests
- testing only controller HTTP status codes while ignoring lifecycle behavior
- mocking away the very framework boundary the test should prove
- relying only on unit tests for JSONB or SQL rewrite behavior

## Done Criteria

This skill is complete for a task when:

- a failing test existed first
- the final tests are green
- the tests prove the framework contract, not just internal method trivia

