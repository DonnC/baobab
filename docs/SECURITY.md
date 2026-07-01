# Baobab Security Architecture

This document defines the intended security model for Baobab.

Your security take is strong and coherent. It fits the framework very well because it treats security as a core platform concern rather than something each module invents independently.


The right overall idea is:

- Spring Security provides the enforcement foundation,
- Baobab metadata provides the permission model,
- tenant isolation is enforced centrally,
- and privileged framework execution paths are explicit and controlled.

## 1. Security Philosophy

Baobab should not treat security as a thin wrapper around APIs.

Security must operate at multiple layers:

- request authentication,
- authorization,
- document lifecycle permissions,
- field visibility,
- tenant isolation,
- integration access,
- and privileged system execution.

This is especially important in the environment Baobab is being designed for.

## 2. Metadata-Driven RBAC

One of the best parts of your design is that permissions are part of the resource definition rather than scattered in handwritten code.

Baobab should therefore treat permissions as metadata-driven framework behavior.

That means:

- roles and permissions belong to the BResource model,
- permission rules are centrally evaluated,
- and controllers and services consume that evaluation rather than hardcoding per-resource rules repeatedly.

This is very aligned with the rest of the architecture.

## 3. Core Permission Model

The baseline permission matrix you described is a strong fit.

Baobab should support resource-level permissions such as:

- `read`
- `create`
- `write`
- `delete`
- `submit`
- `cancel`
- `amend`
- `execute`

Not every one needs to be fully active in v1, but the model should be able to represent them.

## 4. Permission Storage

You proposed a centralized `baobab_permission` table. That still makes sense.

However, it should be read alongside the resource metadata model.

There are two sensible patterns:

- permissions stored directly in resource metadata and materialized into runtime policy,
- or permissions normalized into dedicated permission tables for operational lookup and administration.

Baobab may ultimately use both:

- metadata as the authored definition,
- tables as the runtime/admin representation.

That would be consistent with the rest of the framework.

## 5. Permission Evaluation

A custom `BaobabPermissionEvaluator` integrated into Spring Security is a very good direction.

This gives Baobab a clean bridge between:

- Spring Security enforcement,
- and metadata-driven document permissions.

The core value is that permission checks can be expressed at a high level, while the framework resolves:

- current user,
- current roles,
- target resource,
- requested action,
- tenant context,
- and document state if needed.

That is exactly the kind of cross-cutting framework logic Baobab should own.

## 6. Method Security

The `@PreAuthorize("hasPermission(...)")` idea fits well.

This is a good developer-facing API because it keeps security checks readable while delegating the hard work to the framework's evaluator.

That said, method security should not be the only protection layer. The generic controller, service lifecycle, and field filtering paths should also participate in security enforcement.

## 7. DocStatus-Based Security

This is an important idea and very aligned with document-driven systems.

Baobab should allow permissions to vary by lifecycle state, such as:

- a user may edit a draft,
- but not edit a submitted document,
- while another role may cancel or amend it.

This turns security into a document-lifecycle-aware policy model rather than a flat CRUD matrix.

That is a strong design choice.

## 8. Level-Based Security

The level-based concept is also useful, especially for enterprise forms with layered responsibilities.

This could allow:

- different users to access different sections or levels of a document,
- controlled exposure of advanced or sensitive fields,
- and more nuanced workflow permission models later.

I would treat this as a valuable extension to the base RBAC model.

## 9. Owner-Based Isolation

Owner-based data visibility is another good layer.

This allows rules such as:

- a user can read only records they created,
- unless they also hold a broader supervisory role.

This is a very practical feature in operational systems and fits well with a metadata-driven security model.

It should be treated as an additional filter rule layered on top of normal role permissions.

## 10. Field-Level Security

Field-level security is one of the more important advanced features in your design.

This matters when users may access a document but should not see or edit all fields within it.

Examples:

- salary visible to HR only,
- approval fields visible to supervisors only,
- risk indicators visible to fraud or audit roles only.

Baobab should eventually support:

- field visibility rules,
- field editability rules,
- and filtered API responses based on field-level policy.

This is more advanced than basic document CRUD security, but it is a very good direction.

## 11. Spring Security as the Foundation

Your choice to build on Spring Security is exactly right.

Baobab should not reinvent the whole security stack from scratch.

Spring Security should provide:

- authentication framework,
- security filter chain,
- method security infrastructure,
- principal propagation,
- and integration points for API keys and permission evaluation.

Baobab then layers its metadata-driven authorization model on top.

## 12. API Key Security

The stateless API key model is a good fit for external integrations.

The general design is strong:

- API Key,
- API Secret,
- secret stored hashed,
- request filter validates credentials,
- principal, roles, and tenant context are established.

This is practical for non-browser integrations and internal system-to-system access.

## 13. API Key Filter

A dedicated `BaobabApiKeyFilter` is a sensible implementation direction.

Its responsibility should be:

- read integration credentials from the request,
- validate them,
- resolve the integration principal,
- populate security context,
- and establish tenant context.

This should integrate with the same authorization model as other authenticated paths rather than becoming a separate ad hoc system.

## 14. Multi-Tenancy as Security

This point is crucial:

Tenant isolation is not only a data architecture concern. It is a core security concern.

Baobab should therefore treat tenant enforcement as part of security architecture, not merely as a persistence convenience.

That means:

- tenant context is established at request entry,
- tenant scope is enforced in persistence,
- caches must remain tenant-aware,
- audit logs must remain tenant-aware,
- and administrative bypass must be explicit and controlled.

This is one of Baobab's strongest platform guarantees.

## 15. Shared Database, Discriminator Column

The shared database with `tenant_id` discriminator model is consistent with the rest of the architecture.

Its safety depends on one rule:

developers should not be expected to remember tenant filtering manually.

The framework must enforce it.

This aligns directly with the `BaobabDB` strategy and should remain non-negotiable.

## 16. SYSTEM_MODE

The `SYSTEM_MODE` idea is useful, but it is also one of the most sensitive parts of the whole security model.

The purpose is legitimate:

- background jobs,
- system migrations,
- app installation,
- scheduled routines,
- maintenance tasks.

These sometimes need to operate without a normal user session or with elevated privileges.

## 17. Refinement: SYSTEM_MODE Must Be Explicit

This is where I want to sharpen the design.

`SYSTEM_MODE` should not be treated as a casual bypass switch.

It should be:

- explicit,
- narrow in scope,
- observable,
- auditable,
- and ideally time-bounded to the operation being performed.

In practice, that means:

- system execution context should be deliberately entered and exited,
- actions taken in system mode should be audit logged,
- and the framework should distinguish between:
  - no-user system tasks,
  - same-tenant privileged tasks,
  - cross-tenant maintenance tasks.

This is a much safer model than one global bypass concept.

## 18. Recommended Security Layers

A clean Baobab security stack looks like this:

1. authentication establishes principal identity,
2. tenant context is established,
3. permission evaluator resolves document action rights,
4. field-level rules filter visibility and mutability,
5. `BaseService` and generic controllers enforce lifecycle-aware authorization,
6. `BaobabDB` enforces tenant-safe persistence.

That layered view makes the architecture easier to reason about.

## 19. Relationship to Generic APIs

Because Baobab has a generic resource controller, security cannot be left to per-resource handwritten code.

The generic API layer must participate directly in:

- resource-level permission checks,
- action-level permission checks,
- field filtering,
- owner-based restrictions,
- and tenant-scoped access.

This is another reason metadata-driven authorization is the right direction.

## 20. Relationship to Hooks and Exposed Methods

Hooks and exposed methods increase framework power, which means they also increase security sensitivity.

Baobab should therefore ensure:

- exposed methods are explicitly whitelisted,
- hook execution does not bypass core permission models accidentally,
- and system/internal actions are clearly distinguishable from end-user actions.

Security has to remain coherent even when the framework becomes extensible.

## 21. V1 Scope

For v1, I would recommend a focused security scope:

- Spring Security integration,
- metadata-driven resource-level RBAC,
- tenant-aware request and persistence context,
- API key authentication for integrations,
- owner-based visibility support,
- basic docstatus-aware permission checks,
- explicit internal system execution mode.

Field-level security and deeper level-based controls can begin in the model now, but may not need full execution in the earliest implementation.

## 22. Key Refinements Over the Original Take

Your original security take is strong. The refinements I would keep are:

- think of metadata as the authored permission source, even if runtime tables are used,
- treat tenant isolation as a core security guarantee,
- keep `SYSTEM_MODE` explicit and auditable rather than a vague bypass,
- make generic APIs first-class security enforcement points,
- and let Spring Security remain the enforcement foundation rather than rebuilding everything from scratch.

These refinements make the security model more operationally credible.

## 23. Best Summary

The right mental model is:

Baobab security is layered, metadata-driven, tenant-safe, and framework-enforced.

Spring Security provides the foundation, Baobab metadata defines the permission model, `BaobabDB` enforces tenant-safe data access, and privileged system execution remains explicit and tightly controlled.
