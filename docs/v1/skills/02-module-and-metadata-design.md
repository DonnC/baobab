# Skill 02: Module and Metadata Design

## Use This Skill When

Use this skill when defining or changing:

- app manifests
- module scaffolding
- BResource schemas
- metadata registry contracts
- authored-versus-derived model boundaries

## Objective

Keep Baobab source-of-truth design clean: authored metadata first, serialized metadata second, generated/runtime artifacts downstream.

## Inputs

- module purpose
- resource purpose
- expected fields
- storage strategy
- package and ownership context

## Hard Rules

- Treat metadata as the source of truth.
- Do not let generated Java become the conceptual source.
- Keep module metadata and resource metadata distinct.
- Require stable identifiers for fields if rename-safe evolution matters.
- Be explicit about storage strategy whenever it affects persistence or migration.

## Workflow

1. Define the owning module.
2. Define the module manifest shape and dependencies.
3. Define the BResource identity and naming model.
4. Classify fields into physical, JSONB, or framework-owned system fields.
5. Capture permissions, generation intent, and lifecycle flags in metadata form.
6. Confirm which values should be authored and which should be derived.

## Minimum Module Shape

A module definition should communicate:

- stable app identity
- package identity
- version
- dependencies
- enabled or installed state
- ownership context for resources

## Minimum Resource Shape

A resource definition should communicate:

- resource identity
- owner module
- table identity
- naming rule
- tenant scope
- fields
- storage decisions
- permissions
- generation preferences

## Anti-Patterns

- putting business logic into metadata that belongs in services or hooks
- storing duplicate derived values that can drift
- leaving field storage strategy ambiguous for important fields
- mixing module registry concerns into resource metadata

## Done Criteria

This skill is complete when the metadata shape is expressive enough to drive:

- generation
- persistence
- migrations
- generic API exposure
- permissions

