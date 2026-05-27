---
name: baobab-v1-runtime-resource-api
description: Use when implementing or modifying the executable Baobab runtime path that connects request entry, tenant context, BaseResourceService lifecycle, and BaobabDB document persistence for metadata-defined resources.
---

# Baobab Runtime Resource API

Use this skill when the work touches the first-class runtime chain:

- request entry
- tenant execution context
- generic resource controller
- BaseResourceService orchestration
- BaobabDB execution

Primary references:

- `/docs/ARCHITECTURE-V1.md`
- `/docs/BAOBAB-DB.md`
- `/docs/RESOURCE-MODEL-AND-API.md`
- `/docs/SERVICE-LIFECYCLE.md`
- `/docs/SECURITY.md`
- `/docs/TASK-POC-FLOW.md`

Core rules:

1. Tenant identity must come from framework-managed request or execution context, never the payload.
2. Generic CRUD entry points should stay metadata-driven rather than resource-specific.
3. BaseResourceService owns lifecycle sequencing; BaobabDB owns persistence execution.
4. BaobabDB helper methods should feel document-oriented, not table-oriented.
5. Raw SQL is allowed only as an explicit advanced escape hatch with a fail-closed tenant model.

Preferred sequence:

1. Re-read the resource metadata and security constraints.
2. Add or update tests for request entry, tenant scoping, and persistence behavior.
3. Establish tenant context at the request boundary.
4. Route the request through BaseResourceService rather than directly into BaobabDB.
5. Use BaobabDB helpers such as `getDoc`, `getList`, `save`, `exists`, `count`, and `getValue` where they fit.
6. Keep response shaping generic and lightweight unless the docs require a stricter contract.
7. Add or refine helper methods only when they remove repeated framework logic.

For this repository:

- Favor YAML-backed runtime config.
- Keep class docs clear and senior-level.
- Use Lombok where it reduces noise without hiding framework intent.
- Prefer executable tests over speculative infrastructure claims.
- If PostgreSQL-specific verification is blocked by the environment, keep the runtime code PostgreSQL-shaped and document the gap plainly.
