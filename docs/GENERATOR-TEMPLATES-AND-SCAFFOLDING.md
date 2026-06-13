# Baobab Generator Templates and Scaffolding

This document refines the template and scaffolding ideas behind Baobab's generation-extension model.

Your jot brought together three very useful threads:

- FreeMarker template outputs,
- physical scaffold structure,
- and the distinction between generated plumbing and developer-owned extension files.

That is exactly the right territory for this document.

## 1. Why Templates Matter

Baobab generation should not feel mysterious.

The point of using templates is to make the framework's code generation:

- explicit,
- inspectable,
- versionable,
- deterministic.

This matters because developers need to trust what the framework generates and understand what may safely be edited versus what may be overwritten.

## 2. The Core Generation Pattern

Baobab uses a generation-extension pattern:

- framework-owned generated files provide the plumbing,
- developer-owned scaffolded files provide safe extension points.

This is the central design rule behind all template outputs.

## 3. Main Template Categories

The FreeMarker template set will likely include at least these categories:

- private model templates,
- public model scaffold templates,
- service scaffold templates,
- migration templates,
- optional controller extension templates,
- and possibly manifest or module scaffold templates later.

Each category has different overwrite rules.

## 4. Private Model Template

The `_Document.ftl` idea is one of the strongest parts of the system.

This template should generate a framework-owned abstract or base document class such as:

- `_Vehicle.java`
- `_Loan.java`
- `_Task.java`

Its role is to encode:

- typed fields,
- generated field mappings,
- framework-required base extension,
- and resource identity methods if needed.

This file is always generator-owned.

## 5. Public Model Scaffold Template

The public model scaffold should generate a file like:

- `Vehicle.java`

This file should:

- extend the private model,
- be created only if missing,
- and become developer-owned after creation.

This is where helper methods and resource-specific logic may live safely.

## 6. Service Scaffold Template

The service scaffold should generate a file like:

- `VehicleService.java`

This file should:

- extend `BaseService<Vehicle>`,
- supply resource identity and type hooks,
- and give developers a clear place for domain-specific service logic.

Like the public model, this file should usually be scaffolded once rather than overwritten repeatedly.

## 7. Migration Template

The `Changelog.ftl` idea is also very useful.

Migration templates should generate structured schema-alignment artifacts for physical database changes.

These templates should be informed by:

- resource metadata,
- field storage strategy,
- migration diff classification,
- environment policy.

The exact XML shape can evolve, but the design principle is clear: migration artifacts are generation outputs too.

## 8. Controller Template

This is where I would keep the idea but soften the assumption.

A `VehicleController.java` extension class can be useful for:

- custom whitelisted methods,
- special domain endpoints,
- custom API behavior beyond generic CRUD.

But it should not be required for every resource.

Recommended rule:

- generic API comes from the framework,
- controller extension scaffolding is optional.

That keeps the template set leaner and avoids generating code that many modules may never need.

## 9. Manifest and Module Scaffold Templates

Your jot also naturally points toward module-level scaffolding.

Baobab will likely need templates or scaffold assets for:

- `baobab-app.json`,
- module directory layout,
- possibly module build descriptors or starter files.

These belong to the module scaffold layer rather than the resource scaffold layer, but they are still part of the same generation ecosystem.

## 10. Recommended Overwrite Rules

This is one of the most important parts of the template model.

### Always Overwritten

- private model files,
- generator-owned metadata descriptors,
- generator-owned migration outputs where that policy is chosen.

### Create If Missing

- public model files,
- service files,
- optional controller extension files,
- module starter files.

### Never Overwritten Automatically

- developer-edited public model files,
- developer-edited service files,
- developer-edited optional controller extension files.

Without these rules, the system will eventually damage developer trust.

## 11. Scaffold Layout

Your filesystem sketch is directionally strong and should become a recommended default.

For a module like Fleet, a scaffold could look like:

```text
fleet-app/
├── src/main/resources/
│   ├── baobab-app.json
│   └── baobab/metadata/
│       └── Vehicle.bresource.json
├── src/main/java/com/baobab/fleet/
│   ├── model/
│   │   ├── _Vehicle.java
│   │   └── Vehicle.java
│   ├── service/
│   │   └── VehicleService.java
│   ├── api/
│   │   └── VehicleController.java
│   └── hooks/
└── db/changelog/
```

This should be treated as a strong convention, not as the only possible physical layout forever.

## 12. Resource Metadata File

The resource metadata file such as:

- `Vehicle.bresource.json`

is not generated code in the same sense as Java files. It is the serialized form of the authored resource definition.

That means it should be treated differently from the Java scaffold outputs:

- it is source metadata,
- the generator reads from it,
- the runtime registry loads from it,
- migrations and code artifacts are derived from it.

This distinction is important.

## 13. Template Data Model

For templates to stay stable, the generator should provide a clean template input model.

That model should likely include:

- app identity,
- module identity,
- package names,
- resource name,
- fields,
- field Java types,
- field SQL types,
- storage strategy,
- generation options.

This helps keep templates simple and deterministic.

## 14. FreeMarker as the Right Level of Explicitness

FreeMarker is a good fit because it keeps generation explicit enough that a developer can inspect a template like:

- `_Document.ftl`
- `Document.ftl`
- `Changelog.ftl`

and reasonably understand what the framework is producing.

That transparency matters in an enterprise framework.

## 15. Relationship to the Generic API

One important refinement is worth repeating:

generated resources do not require generated controllers to become API-usable.

If the metadata registry, `BaseService`, and generic resource controller are working, then the resource can already participate in the standard API.

That means controller scaffolding is a convenience extension, not a core generation requirement.

## 16. Relationship to Module Scaffolding

There are really two scaffolding layers:

- module scaffolding,
- and resource scaffolding.

### Module Scaffolding

Creates:

- manifest,
- module folders,
- starter resources,
- packaging defaults.

### Resource Scaffolding

Creates:

- private model,
- public model scaffold,
- service scaffold,
- optional controller scaffold,
- migration artifacts.

This distinction helps keep the generator architecture clearer.

## 17. V1 Scope

For v1, the template/scaffolding system should probably support:

- private model template,
- public model scaffold template,
- service scaffold template,
- migration template,
- module manifest scaffold,
- predictable folder conventions,
- optional controller scaffold only if truly needed.

That is enough to validate the pattern without generating unnecessary complexity.

## 18. Key Refinements Over the Original Jot

The original note was strong. The refinements I would keep are:

- keep metadata files conceptually separate from generated code,
- preserve hard ownership boundaries between generated and developer-owned files,
- treat controller scaffolding as optional,
- treat module scaffolding and resource scaffolding as separate layers,
- and keep FreeMarker templates explicit and stable rather than too clever.

These refinements make the template system easier to trust and maintain.

## 19. Best Summary

The right mental model is:

Baobab templates generate the framework-owned plumbing and scaffold the developer-owned extension points.

That lets the system evolve from metadata while preserving type safety and protecting handwritten business logic.
