# Baobab Resource Model and Generic API

This document refines two foundational ideas in Baobab:

- the universal base resource model,
- and the generic resource API layer.

The earlier jot captured the right direction, but this version tries to place those ideas more cleanly inside the broader architecture we now have: Vant as authoring layer, metadata as source of truth, and Baobab as the runtime interpreter.

## 1. Why These Two Pieces Matter

Baobab only feels like a real framework if two things are true:

- every business resource shares a reliable system-level contract,
- and every resource can be exposed through a generic platform API without handwritten CRUD setup.

That is what makes the framework feel like a platform instead of just a code generator.

## 2. BaseBResource

`BaseBResource` should be the common Java contract for all document-like resources in the framework.

It is not the business definition itself. The business definition lives in metadata. `BaseBResource` is the runtime model contract that every generated or extended resource should inherit from.

In simple terms:

- metadata defines what a resource is,
- generated classes materialize that definition,
- `BaseBResource` provides the common runtime spine.

## 3. What BaseBResource Should Probably Own

The earlier jot was directionally correct. A base resource should likely carry:

- `id` as internal UUID identity,
- `name` as business-readable identity,
- `tenantId`,
- `owner`,
- audit fields such as created and modified timestamps,
- `docstatus` or an equivalent lifecycle state,
- `additionalData` for JSONB-backed dynamic fields.

These are framework-level concerns that should not be redefined independently by each resource.

## 4. Internal ID vs Business Name

One important idea to keep visible is that `id` and `name` solve different problems.

- `id` is the internal stable system identifier.
- `name` is the human-readable business identifier.

Examples:

- `id`: UUID used internally and for reliable identity
- `name`: `VHL-2026-0001`, `LOAN-202603-0042`, `TSK-2026-0010`

Baobab should keep both. That is especially useful in enterprise applications where users want readable references but the system still needs a safe immutable identity.

## 5. Dynamic Field Support

The `additionalData` idea remains strong.

Every BResource should have a JSONB-backed dynamic data map so that:

- flexible fields can be stored without immediate schema churn,
- Vant-authored customizations can move quickly,
- and the framework can support both structured and dynamic evolution.

However, `additionalData` should not become an excuse for a vague model. The resource metadata should still explicitly decide which fields are physical and which are JSONB-backed.

## 6. Lifecycle Hooks

The earlier jot suggested methods such as:

- `validate()`
- `beforeSave()`
- `afterSave()`
- `onTrash()`

That idea is good, but I would refine the ownership:

- resource classes may expose simple overridable hooks,
- `BaseService` should remain the main lifecycle orchestrator,
- and cross-module hooks should live in the dedicated hook system rather than only in the model.

That keeps the architecture cleaner.

Recommended mental split:

- `BaseBResource`: data contract plus light intrinsic behavior,
- `BaseService`: lifecycle orchestration,
- hook system: extension across modules.

## 7. Convenience Accessors for Dynamic Data

Helper methods like `get(key)` and `set(key, value)` for dynamic fields are still useful.

They provide a simple way to work with JSONB-backed data while keeping the generated and extended model usable.

The only caution is that we should not let this become the dominant programming model for everything. Strongly modeled fields should remain first-class where they matter.

## 8. What BaseBResource Should Not Try to Be

`BaseBResource` should not become:

- the metadata registry,
- the main lifecycle engine,
- the authorization layer,
- the database gateway,
- or the source of business definition truth.

Those belong elsewhere.

This matters because frameworks often become messy when the base entity tries to do too much.

## 9. Generic Resource API

The generic controller idea is one of the best parts of the Baobab direction.

If a BResource is defined, the framework should be able to expose it through a standard API without requiring a custom controller for normal CRUD behavior.

That is a major productivity win and aligns with the metadata-driven model.

## 10. What the Generic API Should Provide

A generic resource controller should eventually support:

- list resources,
- get a single resource,
- create,
- update,
- delete,
- metadata-aware filtering,
- pagination,
- sorting,
- and possibly resource metadata retrieval.

That gives new resources immediate utility after definition.

## 11. Good Refinement to the Earlier Controller Idea

The earlier jot resolved services by bean naming convention and reflection:

- `Vehicle` becomes `vehicleService`

That is a valid early idea, but I would refine it now.

Recommended direction:

- controller resolves the target resource through the metadata registry,
- the registry or service registry maps resource identity to the appropriate service,
- bean naming conventions may still be used internally,
- but the controller should not depend only on string manipulation conventions as its core contract.

This is more explicit and more resilient as the platform grows.

## 12. Recommended API Flow

A generic resource API request should likely flow like this:

1. request enters `BaobabResourceController`,
2. controller resolves the BResource definition from the metadata registry,
3. controller resolves the correct service for that resource,
4. security and tenant context are applied,
5. the service executes the lifecycle through `BaseService`,
6. `BaseService` persists through `BaobabDB`,
7. the framework returns the standardized response.

This is cleaner than treating the controller as a reflective shortcut directly into arbitrary beans.

## 13. Relationship Between Controller, Service, and Model

The separation of concerns in your jot is right and worth preserving.

The cleaned-up version is:

- `BaseBResource` defines the common runtime document model,
- `BaobabResourceController` defines the generic web/API entry point,
- `BaseService` defines lifecycle and business orchestration,
- `BaobabDB` defines persistence execution,
- metadata defines what resource exists and how it behaves.

This is one of the central architectural chains in the framework.

## 14. Zero-Code APIs

The "zero-code API" idea is still a major strength.

Once a resource is defined through Vant-authored metadata, Baobab should be able to make that resource available through a standard API before any custom controller is written.

That does not mean "no code ever." It means:

- the baseline CRUD and list behavior is automatic,
- developers add code only when behavior goes beyond the generic path.

That is exactly the kind of leverage the framework is trying to create.

## 15. Type Safety

Your jot also captured an important tension correctly:

Baobab wants the flexibility of metadata-driven systems, but it also wants Java type safety.

The answer is not to choose one over the other. It is to combine them:

- metadata defines the source shape,
- generated private classes make that shape concrete,
- public model classes allow typed extension,
- `additionalData` handles the flexible edge.

That is the right compromise.

## 16. Recommended Base Resource Concerns for V1

For v1 planning, `BaseBResource` should probably stay focused on:

- identity,
- tenant ownership,
- audit data,
- lifecycle state,
- dynamic data access.

It should remain relatively small and stable.

## 17. Recommended Generic API Concerns for V1

For v1 planning, the generic resource controller should probably focus on:

- list,
- get,
- create,
- update,
- delete,
- simple filtering and pagination,
- service resolution via registry,
- standardized error handling.

Advanced querying, bulk operations, workflow actions, and rich search semantics can come later.

## 18. Best Refinements Over the Earlier Jot

The earlier note was strong. The main refinements I would keep are:

- treat metadata as the real source of truth rather than the Java base class,
- keep `BaseBResource` as the runtime contract, not the source definition,
- keep `BaseService` as the lifecycle orchestrator,
- use a registry-backed service resolution model instead of depending only on bean-name convention,
- and make the generic controller a disciplined framework entry point rather than a loose reflection router.

Those refinements make the same idea more robust.

## 19. Best Summary

The right architectural summary is:

- `BaseBResource` gives every resource a common runtime shape,
- `BaseService` gives every resource a common lifecycle,
- `BaobabResourceController` gives every resource a common API surface,
- metadata tells the framework what resources exist,
- and `BaobabDB` ensures persistence happens safely and tenant-aware.

That is the platform foundation behind Baobab's "define once, use everywhere" model.
