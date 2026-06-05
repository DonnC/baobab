# Baobab V1 Architecture Baseline

This document defines the first practical architecture baseline for Baobab. It is intentionally narrower than the long-term vision in `README.md`. The goal is to identify what Baobab v1 must do well, what it can defer, and what technical boundaries should remain stable as the framework grows.

## Purpose of V1

Baobab v1 is not trying to solve the entire framework vision at once.

Its purpose is to prove that a metadata-defined business resource can move through a reliable backend lifecycle inside a Java/Spring/PostgreSQL modular monolith.

V1 should establish confidence in four things:

- the framework can represent business documents as metadata,
- the framework can persist them safely with tenant isolation,
- the framework can generate predictable Java and schema artifacts,
- and the framework can support modular business apps without losing control of the core platform.

## V1 Product Statement

Baobab v1 is a backend-first metadata framework that allows a business app module to define a BResource, generate its server-side artifacts, persist it through a tenant-safe persistence layer, and expose it through a standard resource model.

The desk UI is part of the long-term product direction, but it is not the center of gravity for v1.

Even so, v1 must already reflect one important truth: Baobab's authoring model is Vant-powered. The form or document is the source, and Baobab interprets that authored structure into backend behavior.

## What V1 Must Include

### 1. Modular Monolith Skeleton

Baobab v1 must establish the module structure that the rest of the framework will rely on:

- `baobab-parent`
- `baobab-core`
- `baobab-server`
- at least one app module for proof of concept

This matters because the framework is not only a library. It is a platform with shared contracts and pluggable business modules.

### 2. Base Resource Contract

Baobab v1 must define the canonical shape of a BResource at the Java level.

This includes:

- system identity,
- human-readable naming,
- tenancy,
- audit metadata,
- dynamic field storage,
- lifecycle assumptions.

If this contract is unclear, everything built on top of it becomes inconsistent.

### 3. Metadata Model

Baobab v1 must define a stable metadata structure for a BResource.

This does not need to be complete enough for every future feature, but it must be clear enough to describe:

- the resource name,
- the module it belongs to,
- the table identity,
- fields,
- naming strategy,
- tenant behavior,
- and the generation inputs needed by the backend.

This metadata model should be designed with the expectation that it will eventually be authored through Vant forms rather than only handwritten JSON.

### 4. Tenant-Safe Persistence

Baobab v1 must prove that all core framework persistence goes through `BaobabDB` and that tenant filtering is automatic rather than optional.

This is a non-negotiable architectural rule, especially in a banking or microfinance environment.

```java
// A
@MappedSuperclass
@Data
public abstract class BaseBResource {
    @Id
    private UUID id;
    
    @Column(name = "name", unique = true)
    private String name;

    @Column(name = "tenant_id", nullable = false)
    private UUID tenantId;

    @PrePersist
    public void onPrePersist() {
        if (this.tenantId == null) {
            this.tenantId = TenantContext.getTenantId();
        }
    }
}


// B. Automated Filtering (Hibernate Filter)
//We use a Hibernate Filter to automatically append tenant_id to every query. This is "set and forget."

// Inside baobab-core
@Entity
@Table(name = "baobab_documents")
@FilterDef(name = "tenantFilter", parameters = @ParamDef(name = "tenantId", type = UUID.class))
@Filter(name = "tenantFilter", condition = "tenant_id = :tenantId")
public class BResourceEntity extends BaseBResource {
    @JdbcTypeCode(SqlTypes.JSON)
    private Map<String, Object> data;
}
```

### 5. Naming Strategy

Baobab v1 must generate business-friendly document names consistently and safely under concurrency assumptions.

This means the naming rule format and integration point in the save lifecycle must be defined early.

### 6. Generation Contract

Baobab v1 must prove that metadata can generate predictable source artifacts without overwriting developer-owned code.

The minimum generation pattern is:

- generate private model,
- preserve or scaffold public model,
- generate service scaffold,
- generate schema change artifact.

### 7. First End-to-End Resource

Baobab v1 must demonstrate one complete flow for one document, preferably `Task`.

Without that end-to-end proof, the architecture remains theoretical.

That proof should already respect the rule that the resource definition is conceptually a form-authored document, even if the earliest implementation uses files for simplicity.

## What V1 Should Probably Exclude

These features are aligned with the vision, but they are risky enough that they should not define the success criteria of v1:

- hot class reloading inside a running JVM,
- runtime Java compilation as a required path,
- full low-code Studio UI,
- advanced RBAC matrix management,
- generalized cross-module orchestration,
- highly dynamic runtime schema mutation in production,
- automatic diff-based schema change execution without explicit safeguards.

These can be explored later, but they should not destabilize the kernel.

## Core Architectural Rule

Baobab v1 should be opinionated in one very specific way:

> Metadata may be flexible, but runtime execution must be explicit, predictable, and auditable.

That means:

- generated artifacts should be inspectable,
- schema changes should be traceable,
- tenant isolation should be enforced centrally,
- and business logic extension points should be clear rather than magical.

## Proposed V1 Module Responsibilities

### `baobab-parent`

Responsibilities:

- Maven parent and dependency management,
- shared plugin configuration,
- framework version alignment.

### `baobab-core`

Responsibilities:

- base resource model,
- metadata contracts,
- tenant context,
- naming service,
- `BaobabDB`,
- generation contracts,
- shared annotations,
- base service abstractions.

This is the kernel and should remain small, stable, and heavily protected from accidental sprawl.

### `baobab-server`

Responsibilities:

- Spring Boot runtime host,
- app/module bootstrapping,
- metadata loading,
- REST exposure,
- lifecycle wiring,
- hook registration,
- operational entry point.

The server is also the boundary where Vant-authored structures are interpreted into executable framework behavior.

### App Modules

Responsibilities:

- BResource definitions,
- developer-owned public models and services,
- app-specific hooks,
- domain-specific business logic.

Examples:

- `baobab-task`
- `baobab-loans`
- `baobab-fleet`

## V1 Runtime Flow

The intended baseline runtime flow is:

1. The server starts and loads installed app manifests.
2. The metadata service loads Vant-authored or file-defined BResource definitions into a registry.
3. The generation layer prepares required source or schema artifacts.
4. The migration layer ensures the database structure is aligned with the approved metadata state.
5. Resource operations go through a common service path backed by `BaobabDB`.
6. Every database operation automatically scopes to the active tenant.
7. Hooks may fire at controlled lifecycle points.

This flow is enough to validate the framework concept without yet solving every advanced dynamic behavior.

## Key Design Decisions to Lock Early

There are a few decisions that should be made early because many later components depend on them.

### 1. Metadata Source of Truth

We need to decide whether the canonical metadata source is:

- JSON files in modules,
- database-stored metadata,
- or a hybrid model.

Recommended direction for v1:

- module JSON as the development-time source of truth,
- database tables as the runtime registry cache or managed store later.

This is simpler, versionable, and easier to reason about initially.

Important nuance:

Even if JSON files are used initially, they should be treated as an implementation convenience for v1, not as the deeper product philosophy. The long-term authoring direction remains Vant-powered forms and documents.

### 2. Resource Lifecycle Contract

We need a stable lifecycle such as:

- before naming,
- before validate,
- before save,
- after save,
- before submit,
- after submit,
- before delete,
- after delete.

Even if only a subset is implemented first, the conceptual lifecycle should be defined now.

### 3. Physical vs Dynamic Fields

We need a rule for deciding what becomes a physical PostgreSQL column and what remains in `additional_data`.

Recommended direction for v1:

- system fields are always physical,
- commonly queried business fields can be marked physical,
- less critical or custom fields default to JSONB.

This preserves flexibility while avoiding uncontrolled schema growth.

### 4. Generated vs Handwritten Ownership

We need a hard boundary between files the framework owns and files developers own.

Recommended direction for v1:

- generated files are always prefixed or placed in a generated package,
- public extension classes are never regenerated once created,
- scaffolding should be idempotent and non-destructive.

### 5. Migration Safety Model

We need to decide whether Baobab applies schema changes automatically, semi-automatically, or only after approval.

Recommended direction for v1:

- generate migration artifacts automatically,
- apply them in a controlled explicit step,
- log every schema change clearly.

This is safer for regulated environments.

For a fuller migration model, see `MIGRATIONS.md`.

## Success Criteria for V1

Baobab v1 is successful if we can do the following reliably:

1. Define a `Task` resource in metadata.
2. Generate the corresponding backend artifacts.
3. Create or align the backing PostgreSQL table.
4. Save and query `Task` records through tenant-safe framework services.
5. Extend behavior in developer-owned code without generator conflicts.

And conceptually, the `Task` definition should fit cleanly into the future Vant-authored model rather than feeling like a disconnected backend-only artifact.

If those five things work cleanly, the architecture is proven enough to expand.

## Questions Still Open

These do not block planning, but they should stay visible:

- Should metadata live primarily in files, DB, or both?
- How much of the CRUD layer should be generated versus generic?
- How strict should app module isolation be at compile time?
- Should hooks be synchronous only in v1?
- Should naming sequences live in the database or in a metadata service abstraction?
- What is the minimum RBAC model we need before exposing generic APIs?

## Working Principle

Baobab v1 should optimize for stability of the kernel, not maximum cleverness of the runtime.

That means we should prefer:

- explicit contracts over hidden framework magic,
- generated artifacts over opaque runtime behavior,
- controlled migrations over automatic surprises,
- and one solid end-to-end resource over many half-finished features.
