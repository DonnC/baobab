# Baobab Backend Architecture

This document explains how the main backend services of Baobab fit together as one framework. It is not an implementation document yet. Its purpose is to describe the runtime shape of the platform clearly enough that future design decisions stay aligned.

## Overview

Baobab is a metadata-driven modular monolith for Java Spring Boot. It aims to bring some of the flexibility of Frappe into a type-safe, enterprise-friendly backend architecture.

The key idea is that a business object is defined as a **Baobab Resource (BResource)**, and that resource definition drives:

- app discovery,
- metadata registration,
- code generation,
- schema alignment,
- service lifecycle behavior,
- API exposure,
- permissions,
- and tenant-safe persistence.

Baobab should therefore be understood as a connected platform, not a collection of unrelated utilities.

## 1. App Scaffolding and Discovery

The lifecycle begins with an app module.

An app module is an independent Baobab business package that plugs into the server and is expected to be distributed as its own module or JAR. Each app should include a manifest such as `baobab-app.json` that declares:

- app identity,
- package name,
- version,
- dependencies,
- and installation metadata.

At startup, a loader such as `BaobabAppLoader` should scan the classpath for app manifests and register them into a `BaobabAppRegistry`.

This gives the framework a structured understanding of which modules are installed before it begins loading resources, hooks, and services.

## 2. Metadata Service and Studio

The metadata service is the operational brain of the framework.

It maintains the runtime map of BResource definitions and exposes those definitions to the rest of the platform. In the long-term product model, those definitions are authored through a Vant-powered Studio experience, because the form or document is the source.

The metadata service should be responsible for:

- loading BResource definitions,
- validating their structure,
- keeping a runtime registry,
- serving definitions to the generator,
- serving definitions to the API and UI layers,
- and detecting definition changes over time.

The persisted metadata may live in a table such as `baobab_metadata` or `baobab_doctypes`, likely using JSONB to store the definition payload.

Important architectural rule:

Metadata is the source of truth for business definition intent. Java classes and database migration artifacts are derived from it.

## 3. Generation-Extension Engine

Baobab needs a way to remain metadata-driven without sacrificing Java type safety. That is why the generation-extension model is central to the design.

### Private Model

The private model is generated from metadata and is framework-owned.

Example:

- `_Vehicle.java`

This class should contain the generated structure implied by the resource definition, including physical field mappings and generated boilerplate.

### Public Model

The public model is developer-owned and should be generated once if missing, then preserved.

Example:

- `Vehicle.java`

This is where handwritten business logic or helper behavior belongs.

### Service Layer

The generator may also scaffold a service class such as `VehicleService.java` extending `BaseService<T>`.

This gives each resource a predictable place for:

- validation,
- domain logic,
- custom save behavior,
- and resource-specific orchestration.

### Why This Pattern Matters

The generation-extension engine is what lets Baobab be metadata-driven without making developers fight code generation every time metadata changes.

## 4. Hybrid Persistence and Schema Alignment

Baobab should use PostgreSQL with a hybrid storage strategy.

### Physical Columns

Important, indexed, or frequently queried fields should be stored as relational columns in tables such as `tabVehicle`.

### JSONB

Every BResource should also have an `additional_data` JSONB column for flexible fields, custom fields, and lower-risk evolutions that do not need immediate relational structure.

This is not only a storage choice. It is part of Baobab's migration strategy because it reduces schema churn and allows low-risk metadata changes to move faster.

### Migration Layer

Baobab should use a migration service, likely backed by the Liquibase API, to align the database schema with approved metadata changes.

The refined rule is:

- metadata changes may be immediate,
- generated code changes may be automatic,
- physical schema changes should be planned and applied through a controlled migration model.

For the detailed strategy, see `MIGRATIONS.md`.

## 5. Logic Layer

Baobab's logic layer should ensure that all important document behavior passes through consistent service lifecycles rather than being scattered across controllers or ad hoc utilities.

### BaseService

`BaseService<T>` should centralize the standard resource lifecycle.

This likely includes:

- validation,
- naming,
- before-save hooks,
- persistence,
- after-save hooks,
- delete behavior,
- and possibly workflow transitions later.

The main value is consistency: whether a document is changed through REST, internal code, or a background process, it should go through the same lifecycle rules.

### Hooks

Baobab should support Java-based hooks through an annotation such as `@BaobabHook`.

The idea is that one module can react to the events of another without a hard direct dependency on the other module's service internals.

This requires:

- a hook annotation,
- a hook registry,
- and a startup scanner such as a Spring `BeanPostProcessor`.

### Remote Method Invocation

Baobab may expose selected backend methods to trusted callers through a generic mechanism such as `baobab.call`.

This could be implemented through:

- `@BaobabExpose`,
- a `BaobabMethodController`,
- reflection or registered method dispatch.

This is a useful capability, but it must remain tightly controlled because it can easily become a security and maintenance problem if too open.

### Naming

The naming service should assign business-readable identifiers before insert.

Examples:

- `VHL-2026-0001`
- `TSK-2026-0012`
- `LOAN-202603-0042`

This must work alongside internal UUID identity rather than replacing it.

## 6. Generic REST API and Security

Baobab should expose every BResource through a standard resource API without requiring hand-built controllers for basic CRUD.

A generic controller such as `BaobabResourceController` should eventually provide:

- create,
- read,
- update,
- delete,
- list,
- search,
- and metadata-aware filtering.

This is one of the major productivity wins of the framework.

### Security Model

Security should be integrated at the framework level rather than bolted on in each module.

The intended model includes:

- Spring Security as the foundation,
- metadata-driven RBAC,
- API key access for trusted integrations,
- and tenant-aware request context propagation.

### RBAC

Permissions such as read, write, create, delete, or execute should be expressed in metadata and enforced through framework security rules.

### API Keys

Baobab should support stateless API key authentication for integrations. The security layer should validate the key and derive:

- principal identity,
- roles,
- and tenant context.

### Multi-Tenancy

Multi-tenancy is a first-class rule in Baobab.

Tenant isolation should be enforced by:

- `TenantContext`,
- the persistence layer,
- and framework-level request handling.

This should not be optional or dependent on controller authors remembering to add filters manually.

## 7. BaobabDB as the Framework Gateway

`BaobabDB` is one of the most important services in the entire architecture.

It is more than a wrapper around `JdbcTemplate`. It is the framework's persistence gateway and enforcement point.

Its responsibilities should include:

- tenant-aware query execution,
- helper methods such as `getDoc` and `getList`,
- PostgreSQL JSONB query support,
- common insert and update patterns,
- and a controlled raw SQL escape hatch for advanced reporting or operations.

The raw SQL escape hatch is important, but it should still remain tenant-aware where applicable. That gives developers power without undermining the framework's safety model.

## 8. How These Services Connect

A simple way to think about the whole backend is this:

1. App manifests tell Baobab what modules exist.
2. The metadata service tells Baobab what resources exist.
3. The generator tells Baobab what code and artifacts should exist.
4. The migration layer aligns the database with approved structural changes.
5. `BaseService` governs resource lifecycles.
6. Hooks and exposed methods allow controlled extension.
7. The resource controller exposes a generic API.
8. Security and tenant context enforce who can do what.
9. `BaobabDB` executes the final persistence operations safely.

This is the backend spine of the framework.

## 9. Recommended Refinements to the Original Idea

Your original direction is strong. The refinements I would keep visible are:

- metadata should remain the primary source of truth, even more than generated Java classes,
- Vant should be treated as the authoring surface for modules and documents,
- schema changes should be controlled by migration policy rather than always executed instantly,
- generic method invocation should be tightly whitelisted,
- and `BaobabDB` should be treated as an architectural boundary, not just a convenience API.

These refinements keep the framework ambitious without letting it become unsafe or vague.
