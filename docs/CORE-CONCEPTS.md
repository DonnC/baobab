# Baobab Core Concepts

This document defines the core language of the Baobab framework. Its purpose is to make sure that as we discuss implementation, we use terms consistently and keep the architectural boundaries clear.

One key rule should stay visible throughout this document:

> In Baobab, the form or document is the source. Vant is the authoring layer. Baobab is the interpreter and runtime framework.

## 1. BResource

A **BResource** is the fundamental business object in Baobab.

It is the Baobab equivalent of a Frappe DocType, but adapted to a Java/Spring ecosystem. A BResource is not only a Java class and not only a database table. It is a framework-level definition that ties together:

- metadata,
- generated artifacts,
- persistence behavior,
- lifecycle rules,
- permissions,
- UI rendering intent,
- and business logic extension points.

Examples:

- `Task`
- `Loan`
- `Vehicle`
- `Customer`

In Baobab, the resource definition comes first. Concrete code and schema are derived from it.

In the intended product model, that resource definition is authored through a structured form experience powered by Vant.

## 2. Metadata

Metadata is the canonical descriptive layer for a BResource.

At minimum, BResource metadata should answer:

- What is this resource called?
- Which module owns it?
- What fields does it have?
- Which fields are physical columns?
- Which fields are dynamic?
- How is the human-readable name generated?
- Is the resource tenant-scoped?
- What generation artifacts should exist?

The metadata is the framework's main source of intent.

Baobab should therefore be designed so that this metadata can be naturally captured through Vant forms, not only by manually editing files.

## 3. BaseBResource

`BaseBResource` is the common Java contract shared by all resources.

Its role is to define the stable, framework-owned part of every document. Even when specific resources differ, the framework should be able to rely on this common baseline.

Expected concerns:

- internal identity,
- business name,
- tenant identity,
- ownership,
- audit timestamps,
- status or lifecycle markers,
- dynamic data storage.

This is what allows generic framework services to exist.

## 4. Private Model and Public Model

Baobab uses a split ownership model for generated and handwritten code.

### Private Model

The private model is framework-generated and derived from metadata.

Examples:

- `_Task.java`
- `_Loan.java`
- `_Vehicle.java`

It contains the generated structure that the framework owns. This may include fields, default mappings, generated accessors, or generated annotations depending on the final design.

### Public Model

The public model is developer-owned.

Examples:

- `Task.java`
- `Loan.java`
- `Vehicle.java`

It extends or wraps the generated private model and becomes the place where handwritten domain behavior can live safely.

### Why This Split Matters

Without a split, code generation eventually becomes destructive. With the split, Baobab can regenerate structure while preserving handwritten business logic.

This is one of the most important framework conventions.

## 5. Hybrid Persistence

Baobab does not assume that every field should become a physical table column.

Instead, it uses a hybrid persistence model:

- core system fields are always stored in physical columns,
- important business fields may be stored in physical columns,
- flexible or less frequently queried fields may live in `additional_data` as JSONB.

This supports both structure and flexibility.

The key here is that the metadata should decide field persistence strategy intentionally, not accidentally.

## 6. BaobabDB

`BaobabDB` is the framework-controlled persistence gateway.

It exists because Baobab needs tighter control over tenant filtering, SQL conventions, and JSONB operations than a standard ORM abstraction normally provides.

Its role is to:

- run tenant-safe SQL,
- centralize PostgreSQL JSONB query support,
- provide a common API for framework-level persistence,
- make resource persistence predictable and auditable.

Architecturally, this is not just a helper class. It is a control point.

## 7. TenantContext

`TenantContext` is the runtime holder of the active tenant identity.

Its job is to make the current tenant available to the framework in a thread-safe way so that `BaobabDB` and related services can enforce isolation automatically.

The important idea is this:

Tenant scoping should be a default property of the framework, not something developers remember to add manually.

## 8. NamingService

The `NamingService` generates human-readable business IDs such as:

- `TSK-2026-00001`
- `LOAN-202603-0042`
- `VHL-2026-00123`

This is distinct from internal UUID identity. Baobab should treat these two concepts differently:

- UUID for system identity,
- business name for operational readability and user-facing references.

The naming strategy is part of the resource lifecycle and should be metadata-driven.

## 9. BaseService

`BaseService` is the default business service layer contract for resources.

Its purpose is to centralize resource lifecycle behavior such as:

- validation,
- naming,
- before-save hooks,
- persistence,
- after-save hooks,
- and possibly submit/cancel workflows later.

It should make it easy to implement common behavior once and apply it consistently across resources.

## 10. Metadata Registry

The metadata registry is the runtime map of installed BResource definitions.

It allows the framework to answer questions like:

- what resources exist,
- which module owns each one,
- what fields a resource has,
- how a resource should be stored,
- what generation templates apply.

This registry is the framework's operational awareness of the application model.

Conceptually, the registry is holding authored business definitions whose natural home is the Vant-driven authoring layer.

## 11. Generator

The generator is the component that converts metadata intent into concrete artifacts.

These artifacts may include:

- generated private models,
- public model scaffolds,
- service scaffolds,
- migration files,
- API descriptors later,
- UI descriptors later.

The generator should be deterministic. The same metadata input should always produce the same output shape.

## 12. Migration Layer

The migration layer is responsible for moving the database schema toward the state implied by metadata and generated resource structure.

Even if Baobab later supports highly dynamic runtime migrations, the conceptual principle should remain:

- schema evolution must be controlled,
- inspectable,
- and safe.

For Baobab, migrations are not a side topic. They are part of the main framework story.

## 13. Hook System

The hook system allows a module to react to framework or resource lifecycle events without tight coupling.

Example intent:

- Fleet saves a vehicle,
- Accounts reacts to create an accounting side effect,
- Notifications reacts to send a message.

The event contract belongs to the framework, while the listening logic belongs to app modules.

This gives Baobab extensibility without forcing modules to know each other's internals directly.

## 14. Exposed Methods

Baobab may allow the frontend or other trusted callers to invoke explicitly whitelisted backend methods through a generic mechanism.

This is powerful, but it must remain constrained.

Important principle:

Only methods intentionally exposed by the framework or application should be callable, and authorization must be part of the contract.

## 15. App Module

An app module is a domain package that plugs into the Baobab server.

It contains:

- one or more BResource definitions,
- developer-owned business logic,
- hooks,
- services,
- app metadata such as a manifest.

An app module should feel independently owned while still depending on the stable kernel.

## 16. Server

The server is the runtime host that assembles the framework and installed apps into one deployable application.

It is responsible for:

- bootstrapping Spring,
- loading modules,
- loading metadata,
- wiring services,
- exposing APIs,
- and coordinating lifecycle operations.

## 17. Studio

Studio is the future low-code authoring layer where metadata can be created and changed through a UI rather than edited manually in files.

For now, it is better treated as a future interface over the metadata system, not as the foundation itself.

That distinction is important because the kernel should remain valid even before Studio exists.

But in the Baobab direction, Studio should not be imagined as a disconnected custom frontend. It is better understood as a Baobab app powered by Vant, where the same document-centric philosophy is used to author modules, resources, fields, and customizations.

## 18. A Practical Boundary for V1

To keep the architecture healthy, Baobab v1 should draw these boundaries clearly:

- metadata defines intent,
- generation creates framework-owned artifacts,
- public classes hold handwritten business logic,
- `BaobabDB` owns persistence conventions,
- the server hosts and wires modules,
- and the UI is a consumer of metadata rather than the source of the framework's correctness.

If these boundaries remain clear, the system can grow without becoming chaotic.

## 19. Vant

Vant is the authoring and form-definition engine that Baobab relies on.

Within this architecture, Vant is responsible for the structured user-facing definition experience, while Baobab is responsible for interpreting those definitions into backend runtime behavior.

Examples of things that are conceptually Vant-authored:

- module creation,
- BResource creation,
- field definition,
- customization setup,
- script configuration,
- UI composition.

Examples of things that are conceptually Baobab-executed:

- code generation,
- persistence,
- naming,
- tenant enforcement,
- migrations,
- lifecycle execution,
- backend method exposure.

This separation is important because it keeps the design clean:

- Vant captures intent,
- Baobab operationalizes intent.
