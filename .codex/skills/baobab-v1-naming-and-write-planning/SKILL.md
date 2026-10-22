---
name: baobab-v1-naming-and-write-planning
description: Use when implementing Baobab naming sequences, name generation tokens, sequence persistence, save preparation, or metadata-driven splitting between physical columns and JSON payload data.
---

# Baobab Naming and Write Planning

Use this skill when a logical document is becoming a persisted record.

Primary references:

- `/docs/impl/dynamic-class-gen.md`
- `/docs/impl/baobab-db-relations.md`
- `/docs/gemini-jot/error-handling.md`

Write-planning rules:

1. Document UUID identity and business `name` are different concerns.
2. Naming happens before persistence execution.
3. Naming sequences must be persisted, not memory-only.
4. Naming must be scoped so different document types never collide.
5. Physical fields and JSON payload fields must be split deterministically from metadata.
6. The write plan should be inspectable before SQL executes.

Naming guidance:

- Support template tokens such as `{YY}`, `{YYYY}`, `{MM}`, `{DD}`, and digit runs like `{#####}`.
- Only marked tokens are interpreted by the framework. Other characters are literal.
- If no naming rule is defined, treat `name` as optional and fall back to stable identity behavior rather than inventing hidden conventions.

Performance guidance:

- Cache immutable or slow-changing naming metadata.
- Do not recalculate the same field partitioning repeatedly inside one save path.
- Keep serialization of JSON payload fields centralized.

Error-handling guidance:

- Throw Baobab-native exceptions for invalid templates, missing metadata, naming collisions, and write-plan failures.
- Avoid generic `RuntimeException` or `IllegalStateException` unless the failure is truly unrecoverable framework misuse.
