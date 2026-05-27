# Baobab AI Guide

## Purpose

This guide defines how any AI agent should work on Baobab v1.

Baobab v1 is a backend-first, metadata-driven ERP framework inspired by Frappe and implemented with Java 17+, Spring Boot 3+, and PostgreSQL. The objective is not to build a conventional Spring CRUD app. The objective is to build a tenant-safe framework kernel that can interpret authored resource metadata and expose it through generic platform behavior.

This guide replaces older broad orchestration guidance with a narrower and more accurate v1 operating model.

## Authority Order

When documents disagree, follow this order:

1. `v1/agent-baobab-backend.md`
2. `README.md`
3. `ARCHITECTURE-V1.md`
4. The focused architecture documents in the repo root
5. Older exploratory notes in `v1/`

If a lower-priority document conflicts with a higher-priority document, the higher-priority document wins.

## Project Reality

At the time of writing, this repository is still architecture-and-planning heavy. That is useful. It means implementation patterns are not yet locked in, so agents must be deliberate and conservative when turning the design into code.

The current strongest architectural direction is:

- backend first
- strict TDD
- metadata as source of truth
- modular monolith
- generic resource APIs
- hybrid PostgreSQL plus JSONB persistence
- central tenant enforcement
- controlled generation and migrations
- Task as the first end-to-end proof of concept

## Non-Negotiable Rules

### 1. Strict TDD

Every feature starts with tests.

- Write the failing test first.
- Implement the minimum code to pass.
- Refactor only after green tests.
- Prefer JUnit 5.
- Use Mockito where mocking is appropriate.
- Use Testcontainers for PostgreSQL integration tests, especially JSONB behavior and tenant filtering.

No feature is complete without tests that prove the intended framework behavior.

### 2. Backend-Only Scope for v1

Do not generate Angular, React, Vant Flow, or desk UI code unless explicitly asked for payload contracts or schema shape examples.

The Vant project exists as the authoring reference and must remain untouched unless the user explicitly instructs otherwise:

`C:\Users\DEVELOPER\Documents\Personal\Personal\Projects\vant-flow`

### 3. Tenant Isolation Is Sacred

Tenant isolation is not a convenience. It is a framework guarantee.

- Never trust tenant identity from the request payload.
- Tenant identity must come from framework-managed request or execution context.
- Every persistence path must be tenant-aware by default.
- Background jobs must establish and clear tenant context explicitly.
- Cache keys, audit history, and permission checks must remain tenant-scoped.

### 4. Metadata Is the Source of Truth

Do not treat generated Java or the database schema as the source of truth.

The source order is:

1. authored resource or module definition
2. serialized metadata payload
3. generated artifacts
4. runtime behavior

### 5. No Hardcoded Business CRUD

Do not build hand-written resource controllers such as `VehicleController` for baseline CRUD.

The normal path is:

- metadata registry resolves the resource
- generic controller accepts the request
- service lifecycle processes it
- `BaobabDB` persists it

Resource-specific controllers are optional escape hatches, not the default framework model.

### 6. No JPA-Centric Dynamic Model

Do not model dynamic BResources as ordinary JPA `@Entity` classes.

Baobab v1 should center dynamic framework persistence on:

- metadata
- `JdbcTemplate`
- `BaobabDB`
- physical columns plus `additional_data` JSONB

### 7. Safe Migrations Over Clever Migrations

Never silently drop columns or perform risky transformations automatically.

Prefer:

- metadata-only changes where possible
- JSONB for low-risk evolution
- generated migration plans for physical changes
- explicit approval points for risky structural changes
- soft retirement instead of destructive deletion

### 8. Avoid Runtime Magic as a Foundation

Do not make runtime Java compilation, hot class swapping, or unrestricted reflective invocation foundational for v1.

Those are future possibilities, not v1 assumptions.

## Baobab v1 Success Criteria

Baobab v1 is considered healthy when it can reliably do the following:

1. define a `Task` BResource in metadata
2. load it into a metadata registry
3. generate the required backend artifacts safely
4. align the backing PostgreSQL structure conservatively
5. create and query `Task` records through generic framework services
6. enforce tenant isolation automatically
7. allow developer-owned extensions without generator collisions

## Recommended Implementation Order

Agents should generally work in this sequence unless the user asks otherwise:

1. multi-module backend skeleton
2. core contracts and metadata primitives
3. tenant context and security entry points
4. `BaobabDB`
5. base service lifecycle
6. metadata loading and registry
7. naming service
8. generation and migration planning
9. generic resource API
10. hooks
11. audit and timeline
12. Task proof of concept

## Stable Architectural Decisions for v1

### Core modules

Use a backend module structure centered on:

- `baobab-parent`
- `baobab-core`
- `baobab-server`
- one proof-of-concept app module such as `baobab-task`

### Resource model

Every document-like runtime model should converge on a common base contract with:

- UUID identity
- business `name`
- `tenantId`
- `owner`
- audit timestamps
- lifecycle state such as `docstatus`
- `additionalData`

### Persistence model

Use hybrid storage:

- physical columns for system and frequently queried fields
- JSONB `additional_data` for dynamic or lower-risk fields

### Generic API

The default CRUD path is generic:

- `GET /api/resource/{doctype}`
- `GET /api/resource/{doctype}/{name}`
- `POST /api/resource/{doctype}`
- `PUT /api/resource/{doctype}/{name}`
- `DELETE /api/resource/{doctype}/{name}`

### Security model

Use Spring Security as the enforcement foundation, with Baobab-specific layers for:

- API key authentication
- tenant context establishment
- metadata-driven RBAC
- owner-aware and docstatus-aware checks

### Hook model

Use annotation-driven lifecycle hooks discovered at startup and executed from the service lifecycle.

### Generation model

Use a generated-versus-scaffolded split:

- framework-owned generated files may be rewritten
- developer-owned scaffold files are created if missing and then preserved

### Migration model

Generate migration plans from metadata diffs, not from Java classes as the primary source.

## Explicit Rejections

The following patterns should be rejected unless the user explicitly chooses them:

- one controller or repository per business resource
- runtime trust of tenant values from payloads
- using Redis as a mandatory baseline dependency
- automatic destructive schema cleanup
- bypassing `BaseService` for normal resource lifecycle operations
- bypassing `BaobabDB` for normal framework persistence
- frontend-first implementation before backend kernel proof

## Decision Notes from Existing Repo Docs

The current repo material contains a few tensions. Agents should resolve them as follows:

- Frontend references exist for long-term context, but v1 is backend-first.
- Caffeine is the safer default cache assumption; Redis is optional infrastructure, not a hard requirement.
- Generic method invocation is powerful but security-sensitive and should stay tightly whitelisted.
- Synchronous hooks are a sensible v1 default; async behavior is a later optimization.
- File-based metadata is acceptable for v1 development, but the conceptual source remains Vant-authored forms and documents.
- Runtime dynamic behavior should favor predictability and auditability over maximal magic.

## Required Working Style

When implementing Baobab features, the agent must:

- begin from tests
- reference the metadata model before designing code
- preserve clean separation between metadata, lifecycle, persistence, and migration responsibilities
- keep generated versus handwritten ownership boundaries explicit
- favor simple, inspectable framework mechanisms
- document assumptions when the architecture still has open questions

## Skill Set

Use the project-scoped Codex skills in [`.codex/skills`](../../.codex/skills) as the default operating toolbox for Baobab work.

Each skill file defines:

- when to use it
- its inputs
- hard rules
- workflow steps
- completion criteria

## Definition of Done for AI-Proposed Implementation Work

Before proposing a feature as complete, the agent should verify:

1. tests were written first and now pass
2. tenant behavior is covered
3. metadata implications are covered
4. migration impact is understood
5. generated-versus-handwritten ownership is preserved
6. the solution fits the generic platform model rather than one-off business CRUD

If any of these are not true, the work is incomplete.
