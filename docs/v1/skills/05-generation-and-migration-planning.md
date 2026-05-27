# Skill 05: Generation and Migration Planning

## Use This Skill When

Use this skill when metadata changes may affect:

- generated source artifacts
- scaffolded extension files
- database structure
- data movement
- schema diff behavior

## Objective

Keep generation deterministic and migrations conservative.

## Inputs

- previous metadata state
- new metadata state
- storage strategy
- module and package context

## Hard Rules

- Metadata diff is the primary change signal.
- Generated files and scaffolded files must have clear ownership boundaries.
- Never silently drop columns in normal flows.
- Classify changes before execution.
- Generate before executing.

## Change Classification

Classify changes as:

- metadata-only
- safe structural
- risky transformational

Each class should drive a different response.

## Workflow

1. Compare approved metadata state to proposed metadata state.
2. Determine artifact impacts.
3. Regenerate framework-owned files.
4. Create missing scaffold files only if absent.
5. Build a migration plan for structural changes.
6. Block, warn, or require explicit approval for risky changes.

## v1 Generation Targets

- private model
- public model scaffold
- service scaffold
- migration artifact or migration plan output

## Anti-Patterns

- overwriting developer-owned scaffold files
- deriving migrations primarily from Java classes instead of metadata
- destructive cleanup as part of routine generation
- forcing controller generation for every resource

## Done Criteria

This skill is complete when:

- generation output ownership is explicit
- migration impact is classified
- destructive operations are not hidden
- repeat generation is deterministic

