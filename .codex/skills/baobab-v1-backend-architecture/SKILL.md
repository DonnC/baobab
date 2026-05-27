---
name: baobab-v1-backend-architecture
description: Use when working on Baobab backend architecture, module boundaries, generic resource APIs, lifecycle orchestration, or deciding whether a change fits the backend-first v1 direction. Trigger for Spring Boot kernel work, service/controller boundaries, module discovery, and framework-level design decisions in this repository.
---

# Baobab Backend Architecture

Follow the authority order in `/docs/v1/AI-GUIDE.md`.

Keep every implementation aligned with these repo-specific rules:

1. Build backend-first for v1.
2. Keep metadata as the source of truth.
3. Route baseline CRUD through generic framework paths rather than business-specific controllers.
4. Keep module boundaries explicit: `baobab-core`, `baobab-server`, and app modules.
5. Favor predictable runtime behavior over clever runtime magic.

Read these docs when the task touches architecture:

- `/docs/ARCHITECTURE-V1.md`
- `/docs/BACKEND-ARCHITECTURE.md`
- `/docs/RESOURCE-MODEL-AND-API.md`
- `/docs/SERVICE-LIFECYCLE.md`

When designing code:

- Put shared runtime contracts in `baobab-core`.
- Put Spring Boot runtime hosting and API exposure in `baobab-server`.
- Put app-specific metadata and future domain extensions in app modules under `baobab-apps/`.
- Prefer `application.yml` over `.properties`.
