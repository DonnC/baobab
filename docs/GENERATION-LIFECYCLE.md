# Baobab Generation Lifecycle

This document defines how Baobab should move from authored metadata to generated backend artifacts and usable runtime behavior.

Your jot captured the right big picture:

- a resource is defined through the authoring layer,
- metadata becomes the source of truth,
- code and schema artifacts are generated from it,
- and the framework makes the new resource operational.

That is a core Baobab story.

## 1. Why Generation Exists

Baobab wants two things at the same time:

- metadata-driven flexibility,
- and Java/Spring type-safe runtime structure.

The generation engine is how Baobab reconciles those two goals.

Without generation, the framework becomes too dynamic and weakly structured.
Without metadata, it becomes another manual Spring codebase.

The generation lifecycle is the bridge.

## 2. Source of Truth

The starting point is always the resource definition.

In Baobab's current direction, that means:

- the resource is authored through a Vant-powered form or Studio experience,
- the resulting definition is stored as metadata,
- and that metadata becomes the canonical input for generation.

This is important:

The Java classes are not the source of truth.
The metadata is the source of truth.

## 3. The Trigger

The generation lifecycle begins when a BResource definition changes.

Examples:

- a new resource is created,
- a field is added,
- a field label or layout changes,
- a storage strategy changes,
- permissions are updated.

The metadata system should detect this change and classify its impact:

- generation-only,
- migration-relevant,
- runtime-behavior relevant,
- or some combination.

## 4. What the Generator Produces

Your jot named the right kinds of outputs. Baobab should be able to generate or scaffold at least:

- private model,
- public model scaffold,
- service scaffold,
- migration artifact,
- and possibly resource-specific controller or API descriptors later.

The important distinction is ownership.

## 5. Generated vs Scaffolded Artifacts

Baobab should distinguish carefully between:

- framework-owned generated files,
- and developer-owned scaffolded files.

### Framework-Owned Generated Files

These may be rewritten whenever metadata changes.

Examples:

- `_Vehicle.java`
- generated metadata descriptors
- generated changelog fragments

### Developer-Owned Scaffolded Files

These may be created once, but should not be overwritten casually.

Examples:

- `Vehicle.java`
- `VehicleService.java`
- optional controller extension classes if such a pattern survives

This rule is essential. Without it, the generation model becomes destructive.

## 6. The Private Model

The private model remains one of the best ideas in the architecture.

Example:

- `_Vehicle.java`

It should contain the generated structure implied by metadata:

- typed fields,
- mappings,
- boilerplate accessors if needed,
- framework-owned annotations or descriptors if needed.

Developers should never edit this file directly.

## 7. The Public Model

The public model gives developers a safe extension point.

Example:

- `Vehicle.java`

It should extend the private model and provide a place for handwritten domain behavior that survives regeneration.

This preserves type safety while still allowing metadata to evolve.

## 8. Service Generation

Your jot included `VehicleService.java`, and that still makes good sense.

Baobab should likely scaffold a service class extending `BaseService<T>` so every resource has:

- a predictable lifecycle entry point,
- a place for custom domain logic,
- and a stable location for further extension.

Scaffolding a service is more useful than forcing teams to start from scratch every time.

## 9. Controller Generation

This is one place where I would refine the earlier idea more strongly.

If Baobab already has a solid generic `BaobabResourceController`, then resource-specific controllers should not be assumed as mandatory output for every resource.

Recommended direction:

- generic CRUD API comes from the framework controller,
- resource-specific controllers are optional extension points only when needed,
- therefore controller generation should be optional or even deferred.

This keeps the framework simpler and avoids unnecessary code churn.

## 10. Migration Artifact Generation

The generator should also participate in schema alignment by producing migration artifacts when metadata changes affect physical storage.

Examples:

- Liquibase changelog files,
- migration plan fragments,
- or structured migration descriptions that a migration service later executes.

This ties generation directly into the migration model.

## 11. Determinism

The generator should be deterministic.

That means:

- same metadata input,
- same template version,
- same framework rules,

should produce the same output.

This is important for trust, debugging, and source control sanity.

## 12. Template Engine

FreeMarker is still a strong choice for Baobab generation.

Why it fits:

- templates stay inspectable,
- output is predictable,
- the framework can version template behavior,
- and developers can understand what is being generated.

That is preferable to overly opaque codegen approaches.

## 13. The Generation Lifecycle

A clean conceptual flow looks like this:

1. a resource definition is created or changed,
2. the metadata store is updated,
3. the framework computes what artifacts are affected,
4. framework-owned files are regenerated,
5. missing developer-owned scaffolds are created if needed,
6. migration artifacts are produced when storage changes require them,
7. the resource becomes available through the runtime registry and generic API.

This is the core lifecycle we should keep in mind.

## 14. Runtime Availability

Your jot imagined the new resource becoming immediately usable through the generic API once generation and migration complete. That direction is right conceptually.

But we should separate:

- making the resource operational in the framework,
- from hot-swapping arbitrary newly compiled Java classes in production.

Those are not the same level of complexity.

## 15. Dynamic Compilation and Reload

This is the biggest area where I would refine the jot.

The idea of using `JavaCompiler` plus a custom class loader is technically interesting, but it is also one of the highest-risk parts of the architecture.

Recommended planning position:

- treat runtime compilation and class reloading as an advanced future capability,
- do not make it a foundational assumption for v1,
- and design the generation system so it is still useful without hot reload.

This matches the earlier v1 architecture direction much better.

In practical terms:

- v1 can generate artifacts and require a controlled rebuild/restart path,
- later versions may explore more dynamic loading where it is worth the complexity.

## 16. Generation and the Generic API

One of the cleanest parts of the architecture is that generated resources do not need bespoke controllers to become useful.

If the metadata registry, `BaseService`, and generic resource controller are working, then once a resource definition is installed and generated, the framework can expose it through:

- `GET /api/resource/{doctype}`
- `GET /api/resource/{doctype}/{name}`
- `POST /api/resource/{doctype}`

and related generic endpoints.

That is a major leverage point.

## 17. Relationship to Vant

This generation lifecycle should always be read through the Vant relationship:

- Vant is the authoring surface,
- the resource definition is the source,
- the generator translates that source into typed backend artifacts,
- Baobab runtime interprets and executes those artifacts.

That keeps the whole platform story coherent.

## 18. V1 Scope

For v1, I would keep the generation lifecycle scope disciplined:

- metadata-defined resource changes,
- private model generation,
- public model scaffold generation,
- service scaffold generation,
- migration artifact generation,
- generic API availability through the framework controller,
- no mandatory runtime hot compilation requirement.

That is already enough to prove the architecture.

## 19. Key Refinements Over the Original Jot

The original direction was strong. The refinements I would keep are:

- metadata is the true source of truth,
- generated and scaffolded artifacts must have clear ownership boundaries,
- resource-specific controllers should be optional rather than assumed,
- migration artifacts should be first-class generation outputs,
- and runtime hot compilation should be treated as advanced, not foundational.

These changes make the generation story more realistic without losing ambition.

## 20. Best Summary

The right mental model is:

Baobab generation turns Vant-authored resource definitions into stable backend artifacts that the framework can persist, expose, and extend safely.

That is how Baobab bridges metadata flexibility with Java type safety.
