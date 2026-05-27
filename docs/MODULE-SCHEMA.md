# Baobab Module Schema

This document defines the intended shape of a Baobab module, also referred to as an app.

This was the major missing planning piece. We already had a good picture of:

- resource definitions,
- generation,
- services,
- persistence,
- hooks,
- migrations,

but not yet the authored structure of the app container that owns those resources.

## 1. What a Module Is

A module is the primary unit of modularity in Baobab.

It is the container and namespace for one business domain or capability set, such as:

- Fleet,
- Loans,
- Accounts,
- Fraud,
- Task Manager.

In runtime terms, a module is an independently packaged business unit that plugs into the Baobab server. In authoring terms, it is also a structured definition that should ultimately be created and managed through a Vant-powered form-driven process.

## 2. Why Module Schema Matters

Baobab is not only about documents. It is also about how those documents are grouped, discovered, versioned, loaded, and related to each other.

The module schema must therefore answer:

- what the module is called,
- what its package identity is,
- what resources it owns,
- what other modules it depends on,
- whether it is installed or enabled,
- and where its generated and handwritten artifacts belong.

Without that, resource-level metadata floats without a clear container.

## 3. Source of Truth

The module definition should follow the same architectural philosophy as the rest of Baobab:

- the authored definition is the source,
- Vant is the authoring layer,
- JSON is one stored representation,
- runtime registries are derived operational structures.

That means `baobab-app.json` is important, but it should be understood as a serialized module manifest, not the deeper philosophical source of truth by itself.

## 4. The Two Main Module Representations

The module concept will likely exist in two related forms.

### Authored Module Definition

This is the conceptual module definition created through the Vant-powered authoring experience.

It includes:

- module identity,
- labels,
- dependencies,
- packaging metadata,
- and installation intent.

### Serialized Manifest

This is the module's stored machine-readable form.

Examples:

- `baobab-app.json` in module resources,
- metadata snapshot in a registry table,
- exported module package metadata.

This is the representation used by loaders and registries.

## 5. Recommended Top-Level Module Shape

A module definition should likely contain:

- identity,
- packaging,
- dependencies,
- installation state,
- discovery metadata,
- resource ownership.

That gives Baobab enough information to reason about the app as a first-class unit.

## 6. Suggested Module Attributes

The names can still evolve, but the concepts should remain close to this.

### Identity

- `app_id`
- `app_name`
- `app_label`

Recommended meaning:

- `app_id`: stable unique identifier such as `fleet`
- `app_name`: internal technical name such as `baobab-fleet`
- `app_label`: human-friendly label such as `Fleet`

### Packaging

- `package_name`
- `artifact_id`
- `version`

Recommended meaning:

- `package_name`: base Java package such as `com.baobab.fleet`
- `artifact_id`: build/package identity
- `version`: module version

### Dependencies

- `dependencies`

This should list module IDs that must be present or loaded before the module is fully active.

### Installation and Activation

- `installed`
- `enabled`
- `autoload`

These may not all be needed in v1, but the model should have room for them.

### Discovery Metadata

- `manifest_version`
- `author`
- `description`

These are useful for tooling, registration, and administration.

### Resource Ownership

- `resources`

This can optionally list the BResources owned by the module, though in some designs the loader may derive that from the metadata directory rather than requiring it to be fully duplicated in the manifest.

## 7. Relationship Between Module and BResource

This is one of the most important relationships in the framework.

The module-to-resource relationship is hierarchical:

- a module owns one or more BResources,
- each BResource belongs to exactly one owning module,
- the module provides namespace, packaging, and loading context,
- the resource provides business definition and runtime behavior.

Examples:

- module `fleet` owns resource `Vehicle`
- module `loans` owns resource `Loan`
- module `task` owns resource `Task`

This separation is clean and should stay visible.

## 8. Module Registry vs Resource Registry

Baobab will likely need both:

- an app/module registry,
- and a resource metadata registry.

The app registry answers:

- which modules exist,
- which are installed,
- what their dependencies are.

The resource registry answers:

- which resources exist,
- which module owns each one,
- how each resource behaves.

These are related but not the same.

## 9. The Manifest

The idea of `baobab-app.json` is still strong and should remain central.

This file should act as the deployable module's identity card.

It should likely include:

- module identity,
- package identity,
- version,
- dependency list,
- basic descriptive metadata.

This gives the `BaobabAppLoader` enough information to register modules at startup.

## 10. Suggested Manifest Example

This is a conceptual example, not a final schema.

```json
{
  "app_id": "fleet",
  "app_name": "baobab-fleet",
  "app_label": "Fleet",
  "package_name": "com.baobab.fleet",
  "artifact_id": "baobab-fleet",
  "version": "0.1.0",
  "manifest_version": "1",
  "dependencies": ["accounts"],
  "installed": true,
  "enabled": true,
  "author": "Baobab Team",
  "description": "Fleet management module for vehicles and related operations."
}
```

## 11. Database Registry Shape

Your jot suggested a `baobab_app` or `baobab_modules` table. That still makes sense.

This registry table should probably track:

- `app_id`
- `app_name`
- `app_label`
- `package_name`
- `version`
- `dependencies`
- `installed`
- `enabled`
- `manifest_payload`
- audit timestamps

The most useful refinement here is probably to retain the original manifest payload as JSONB in addition to extracting important queryable columns.

That gives Baobab both flexibility and operational convenience.

## 12. Module Lifecycle

Baobab should think about module lifecycle explicitly.

A simple conceptual lifecycle is:

1. module authored,
2. manifest created,
3. scaffold generated,
4. resources added,
5. module built or packaged,
6. module discovered by server,
7. module registered,
8. module enabled,
9. resources loaded into metadata registry.

This lifecycle helps keep module behavior coherent.

## 13. Discovery and Registration

The `BaobabAppLoader` direction is good and should remain central.

At startup, the framework should:

1. scan for module manifests,
2. parse them,
3. validate dependency order and compatibility,
4. register them in the app registry,
5. load their resources into the metadata service,
6. expose their services, hooks, and extensions to the server runtime.

This is the module boot path.

## 14. Filesystem and Package Layout

The scaffold structure from your jot is useful, but I would frame it as a recommended layout rather than a fixed immutable law.

A strong default layout might be:

```text
<module-root>/
├── src/main/resources/
│   ├── baobab-app.json
│   └── baobab/metadata/
│       └── <Resource>.bresource.json
├── src/main/java/<package>/
│   ├── model/
│   ├── service/
│   ├── api/
│   └── hooks/
└── db/changelog/
```

This is a sensible module default because it keeps:

- manifest,
- resource metadata,
- generated and handwritten Java code,
- and migrations

in predictable places.

## 15. Module Scaffold vs Resource Scaffold

This distinction is important:

- module scaffold creates the app container and package structure,
- resource scaffold creates the document-specific artifacts inside that module.

Examples:

- module scaffold creates `baobab-app.json`, folders, and base build structure,
- resource scaffold creates `_Vehicle.java`, `Vehicle.java`, `VehicleService.java`, and related artifacts.

This is a helpful separation for planning and tooling.

## 16. Inter-Module Communication

Your jot mentioned hooks and Spring injection as two interaction paths. That still feels right.

Recommended hierarchy:

- hooks for decoupled lifecycle reactions,
- direct service injection only where compile-time coupling is intentional and justified.

This keeps modules flexible without pretending they are isolated microservices.

## 17. Packaging Model

This is one place where I want to refine the wording.

The strongest long-term idea is that modules are independently buildable and packageable units.

But for v1, we do not need to over-commit too early to every packaging mode.

Recommended v1 position:

- modules are distinct Maven modules or JAR-producing units,
- the server can discover and load them,
- deployment may still be as one larger assembled server artifact initially.

Later, packaging and deployment flexibility can grow.

This is more grounded than assuming every module instantly becomes a fully isolated executable artifact.

## 18. Production Deployment

Your jot described fat JAR packaging. That is a valid deployment strategy, but it should be treated as one deployment shape, not the only defining concept of modularity.

The important architectural point is:

- module boundaries exist in code, metadata, registry, and ownership,
- deployment can package those modules together into one operational server if desired.

This preserves the modular monolith idea more clearly.

## 19. Relationship to Vant

This module model should be read through the Vant lens as well.

Eventually:

- creating a module is a Vant-powered authoring flow,
- editing module metadata is a Vant-powered authoring flow,
- and resource creation happens inside that module context through authored forms.

So the module is not just a filesystem folder. It is an authored platform object.

## 20. V1 Scope

For v1, the module schema should probably support:

- manifest identity,
- base package identity,
- dependency list,
- installed/enabled state,
- module discovery,
- link to owned resources,
- predictable scaffold layout.

That is already enough to support the first app proof of concept.

## 21. Key Refinements Over the Original Jot

The original direction was strong. The refinements I would keep are:

- module schema should be treated as authored metadata, not only a build artifact,
- module registry and resource registry should remain distinct,
- filesystem layout should be a strong convention rather than a rigid assumption,
- resource-specific controllers should stay optional,
- and packaging strategy should stay flexible while the architecture matures.

These changes make the module concept more robust and less tied to one early implementation shape.

## 22. Best Summary

The right mental model is:

A module is Baobab's business-domain container.

It owns resources, carries packaging and dependency identity, participates in discovery and registration, and gives the modular monolith its modular boundaries.
