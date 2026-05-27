# Baobab Migration Strategy

This document defines the intended migration model for Baobab when fields or document definitions change.

The core principle is:

> Metadata can change quickly. Database structure should change safely.

Baobab should automate as much of schema evolution as possible, but it should not turn database changes into invisible runtime magic. In a banking or microfinance environment, migrations must remain auditable, predictable, and conservative.

## 1. Migration Philosophy

Baobab uses a metadata-driven migration model.

When a BResource changes, the framework should determine whether that change affects:

- metadata only,
- generated code only,
- database structure,
- data transformation,
- or some combination of the above.

The migration engine should then choose the safest valid path.

## 2. Why Baobab Can Be Safer Than Traditional Schema-First Systems

Baobab is not forced to create a physical database migration for every field change because it uses a hybrid persistence model:

- core and high-value fields can be stored as physical columns,
- flexible or custom fields can be stored in `additional_data` as JSONB.

This is important because it lets the framework separate:

- changes that need relational structure,
- from changes that only need metadata-level evolution.

That is one of Baobab's biggest advantages.

## 3. The Three Levels of Change

Baobab should classify field changes into three categories.

### Level A: Metadata-Only Changes

These are changes that should not require a physical migration.

Examples:

- label change,
- help text change,
- UI ordering,
- placeholder change,
- display behavior,
- permissions metadata changes that do not alter storage,
- adding a new JSONB-backed field.

These can be applied immediately at the metadata level.

### Level B: Safe Structural Changes

These are changes that affect the database structure but are safe enough for guided automation.

Examples:

- adding a new nullable physical column,
- adding a new indexed column,
- widening a field where the database change is non-destructive,
- renaming a column where the mapping is unambiguous,
- adding supporting indexes.

These should result in generated migration artifacts that Baobab can usually apply automatically or semi-automatically depending on environment policy.

### Level C: Risky or Transformational Changes

These are changes that may break data, reinterpret meaning, or require record-by-record transformation.

Examples:

- changing field type in a lossy way,
- converting a JSONB-backed field into a physical relational column with existing data,
- splitting one field into multiple fields,
- merging fields,
- dropping a non-empty column,
- changing constraints when existing records may violate them.

These should never be silently auto-applied. They require an explicit migration plan.

## 4. The Migration Lifecycle

When a field changes, the intended Baobab flow should be:

1. A user or developer edits the BResource definition through a Vant-powered authoring form.
2. The metadata store is updated.
3. Baobab computes a diff between the previous approved definition and the new definition.
4. The diff is classified into metadata-only, safe structural, or risky transformational changes.
5. Generated Java artifacts are updated as needed.
6. Liquibase change artifacts are generated for physical schema changes.
7. The system either:
   - applies the change automatically,
   - queues it for approval,
   - or pauses for a manual data migration plan.
8. The metadata registry and runtime state are updated to match the approved outcome.

This allows the same metadata change flow to support both safe flexibility and operational control.

## 5. Role of JSONB in Migration Automation

JSONB is not only a storage optimization. It is part of Baobab's migration strategy.

Because many new fields can live inside `additional_data`, Baobab can support rapid customization without forcing a table alteration every time a field is added.

That means:

- new descriptive fields can appear quickly,
- UI changes can go live quickly,
- many low-risk customizations avoid heavy schema churn,
- and physical migrations are reserved for fields that truly need relational treatment.

This helps reduce operational risk dramatically.

## 6. Role of Liquibase

Liquibase should be Baobab's schema execution layer for physical database changes.

Baobab should use Liquibase programmatically, but the important design principle is not merely "runtime execution." The important principle is:

- diffs are generated from metadata intent,
- migration artifacts are explicit,
- executed changes are logged,
- and rollback or manual review remains possible where needed.

Liquibase gives Baobab structure, auditability, and operational discipline.

## 7. Recommended Diff Model

Baobab should not compare only Java classes to the database. That would be too indirect.

The cleaner model is:

1. compare previous BResource metadata to new BResource metadata,
2. determine intended storage changes,
3. generate Java artifacts from the new metadata,
4. generate Liquibase changes from the metadata diff and storage rules,
5. align the database.

In other words:

The primary source of truth is metadata, not the Java class.

The Java class is generated from metadata, and the migration plan should also be generated from metadata.

## 8. Field Change Scenarios

### Adding a New Field

Baobab should ask:

- Is this field JSONB-backed or physical?
- Is it required immediately?
- Does it need an index?

Recommended behavior:

- JSONB-backed field: metadata update only, no physical migration.
- nullable physical field: generate `ADD COLUMN`, then apply according to policy.
- required physical field with existing data: require default value or data patch strategy.

### Renaming a Field

Baobab should treat rename as a first-class operation, not as "drop old, add new."

Recommended behavior:

- keep a stable internal field identity in metadata,
- detect that the field meaning is unchanged but the name changed,
- generate `renameColumn` only for physical fields,
- update the metadata mapping for JSONB-backed fields.

This is much safer than inferring rename from two unrelated changes.

### Changing Field Type

Baobab should classify this carefully.

Recommended behavior:

- safe widening changes may be auto-generated,
- ambiguous or lossy changes must pause,
- the system should require a declared transformation path where existing data is affected.

Examples:

- `int` to `bigint`: likely safe
- `string` to `date`: risky
- `jsonb` text value to numeric column: risky unless transformed

### Deleting a Field

Baobab should avoid destructive deletion by default.

Recommended behavior:

- remove or hide the field at the metadata/UI level,
- stop using it in generated code,
- retain the underlying physical column or JSONB data initially,
- mark it as deprecated or retired in metadata,
- allow cleanup only through an explicit archival or purge workflow later.

This "soft delete for schema" approach is much safer than immediate column drops.

## 9. Soft-Retire Strategy

For regulated or sensitive environments, Baobab should prefer soft retirement over immediate destruction.

Examples:

- a removed field remains marked as retired in metadata,
- a physical column is left in place until an explicit cleanup phase,
- a legacy field may be renamed internally for visibility,
- the UI no longer surfaces the field,
- generated models stop exposing it for normal use.

This protects data while still allowing the product model to evolve.

## 10. Data Patches and Transformations

Some changes need more than DDL. They need data transformation.

Baobab should support explicit data patch steps for cases such as:

- backfilling a newly required field,
- converting one value type into another,
- deriving a new field from existing records,
- moving data from JSONB into a physical column,
- splitting or merging fields.

Your idea of using Liquibase custom changes or standard Java migration tasks is strong. I would refine it like this:

- Baobab should treat data patches as first-class migration units,
- they should be versioned and logged,
- and they should be able to use `BaobabDB` so tenant rules and framework conventions stay consistent.

## 11. Environment Modes

Baobab should probably support different migration policies by environment.

### Development Mode

Recommended behavior:

- apply safe structural migrations automatically,
- allow rapid iteration,
- warn but do not overburden the developer.

### Test or Staging Mode

Recommended behavior:

- generate migrations automatically,
- apply only approved or explicitly enabled structural changes,
- surface risky changes clearly.

### Production Mode

Recommended behavior:

- never apply risky structural changes silently,
- require approval or an explicit rollout step for physical migrations,
- require manual confirmation for destructive or transformational changes,
- maintain a clear audit log.

This makes the framework practical without being reckless.

## 12. Metadata Sync at Startup

Baobab should synchronize metadata at startup, but with care.

The startup process should:

- load installed module definitions,
- compare them with the persisted metadata registry,
- detect drift,
- register changes for migration planning,
- and decide whether the environment allows automatic alignment.

Important refinement:

Startup sync should not mean "blindly alter production schema on boot." It should mean "detect and reconcile according to environment policy."

## 13. Recommended Internal Services

To keep the migration model clean, Baobab will likely need a few distinct services:

- `MetadataDiffService`
- `FieldStorageStrategyResolver`
- `MigrationPlanService`
- `LiquibaseExecutionService`
- `DataPatchService`
- `SchemaDriftService`

These names may change, but the responsibilities should remain separate.

## 14. Migration Output Model

Instead of thinking only in terms of raw DDL, Baobab should think in terms of a migration plan object.

That plan might contain:

- metadata updates,
- generated code updates,
- structural changes,
- index changes,
- data patch steps,
- warnings,
- required approvals,
- rollback notes.

This is more expressive than a single SQL statement and fits the framework better.

## 15. Recommended Safety Rules

Baobab should adopt these default migration rules:

- never drop columns automatically in production,
- never silently coerce risky type changes,
- treat rename as an explicit operation,
- prefer JSONB for fast low-risk customization,
- keep migration logs auditable,
- generate before executing,
- separate planning from execution.

These rules are likely to matter more than the exact implementation details.

## 16. Best Summary of the Baobab Approach

Baobab automates migrations by using metadata as the source of truth, JSONB to reduce unnecessary schema churn, and Liquibase as the controlled execution layer for physical database changes.

The refinement I would add to your original idea is this:

- metadata updates can be fast,
- generated code updates can be automatic,
- safe schema changes can be guided,
- risky data changes must be explicit,
- and deletion should default to soft retirement, not destruction.

That feels much closer to a bank-friendly, enterprise-safe version of metadata-driven automation.
