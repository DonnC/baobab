# Skill 06: Security, Permissions, and Execution Context

## Use This Skill When

Use this skill for:

- Spring Security integration
- API key filters
- request entry behavior
- RBAC
- owner-aware and docstatus-aware checks
- system mode
- background jobs

## Objective

Make security a framework concern rather than something each module reinvents.

## Inputs

- authentication entry point
- resource metadata permission model
- user or integration identity
- tenant execution requirements

## Hard Rules

- Spring Security is the enforcement foundation.
- Tenant establishment is part of security, not only persistence.
- Generic APIs must enforce authorization directly.
- System execution must be explicit and auditable.
- Background work must establish and clear tenant context deliberately.

## Workflow

1. Establish principal identity.
2. Establish tenant context.
3. Resolve resource-level permissions from metadata or runtime policy.
4. Apply owner and docstatus rules where relevant.
5. Enforce service and persistence execution inside the resolved context.

## v1 Security Scope

- API key authentication
- metadata-driven resource-level RBAC
- tenant-aware request context
- owner-aware access support
- basic docstatus-aware checks
- explicit internal system execution mode

## Anti-Patterns

- payload-driven tenant identity
- per-resource ad hoc authorization logic for generic CRUD
- invisible system bypass flags
- background tasks that reuse thread context carelessly

## Done Criteria

This skill is complete when:

- the request path establishes tenant and principal correctly
- authorization is enforced before business persistence
- privileged execution is explicit
- tests cover denial as well as success paths

