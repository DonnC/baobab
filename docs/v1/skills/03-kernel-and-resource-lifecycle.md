# Skill 03: Kernel and Resource Lifecycle

## Use This Skill When

Use this skill when building:

- `BaseBResource`
- `BaseService`
- metadata registry integrations
- generic resource controller behavior
- hook execution points

## Objective

Turn metadata-defined resources into a predictable and reusable runtime lifecycle.

## Inputs

- resource metadata
- target lifecycle operation
- service and controller boundaries
- hook requirements

## Hard Rules

- Lifecycle orchestration belongs in `BaseService`, not controllers.
- Generic CRUD belongs in the framework path, not business-specific controllers.
- Resource models stay lean; they do not become registries or persistence engines.
- Hooks fire from trusted lifecycle points.

## Canonical Flow

1. Request or internal operation resolves the target resource metadata.
2. The framework resolves the service for that resource.
3. `BaseService` applies naming, validation, hooks, and persistence orchestration.
4. `BaobabDB` executes tenant-safe persistence.
5. Audit, hooks, and response shaping follow the lifecycle contract.

## Required Lifecycle Points for v1

- get single document
- get list
- create
- update
- delete or archive
- before save
- after save
- basic delete hooks

## Anti-Patterns

- controller-driven business lifecycle logic
- direct persistence from controllers
- custom domain actions bypassing standard save behavior without explicit justification
- putting cross-module reactions directly into core services instead of hooks

## Done Criteria

This skill is complete when the lifecycle is:

- generic
- metadata-aware
- testable
- tenant-safe
- extension-friendly

