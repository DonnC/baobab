# Skill 07: Task POC Execution

## Use This Skill When

Use this skill when validating Baobab end to end through the first proof-of-concept resource.

## Objective

Use `Task` to prove that the Baobab kernel is real, coherent, and worth expanding.

## Inputs

- Task metadata definition
- selected physical fields
- selected JSONB fields
- naming rule
- test and migration strategy

## Hard Rules

- Keep the first Task resource simple.
- Use it to prove framework behavior, not domain complexity.
- Ensure it exercises both physical and JSONB-backed storage.
- The POC must still honor strict TDD and tenant safety.

## Recommended Task Shape

Suggested fields:

- `subject`
- `description`
- `status`
- `priority`
- `due_date`
- `assigned_to`

Suggested defaults:

- `subject` required
- `status` defaults to `Open`
- `priority` defaults to `Medium`

## Recommended First Storage Split

Physical first:

- `id`
- `name`
- `tenant_id`
- `owner`
- `subject`
- `status`
- `priority`
- `due_date`
- audit timestamps

JSONB first:

- `description`
- `assigned_to`
- low-risk future custom fields

## Workflow

1. Define Task metadata.
2. Load Task metadata into the registry.
3. Generate or scaffold Task artifacts.
4. Align the `tabTask` schema conservatively.
5. Create Task through the service lifecycle.
6. Read and list Task through tenant-safe framework paths.
7. Add one small handwritten extension and prove generator safety.

## What This POC Must Prove

- metadata can define a resource clearly
- generation is useful but non-destructive
- persistence handles hybrid storage
- tenant safety is automatic
- generic framework services are viable

## Anti-Patterns

- using Task as an excuse to add advanced workflow engines too early
- skipping JSONB entirely
- skipping naming because UUID already exists
- bypassing the generic framework path with one-off code

## Done Criteria

This skill is complete when Task can be:

- defined
- generated
- migrated safely
- created
- retrieved
- extended safely

through the normal Baobab framework path.
