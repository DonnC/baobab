# Baobab

Baobab is a metadata-driven application framework for Java 17+ and Spring Boot, inspired by Frappe and designed for environments where external platforms are difficult to adopt. It is intended to help teams build internal enterprise software faster while staying inside a familiar, bank-friendly technology stack.

Baobab is not a conventional Spring Boot application. It is a modular monolith framework where every business object is a **Baobab Resource (BResource)** defined by metadata. That metadata drives persistence, validation, permissions, API exposure, UI rendering intent, and code generation.

Baobab is also not being imagined in isolation from Vant. The authoring experience for Baobab is Vant-powered. In practical terms, the form is the source, Vant is the authoring layer, and Baobab is the backend framework that interprets and operationalizes that source.

## Vant Flow

The workspace also contains the separate Vant Flow project at:

`C:\Users\DEVELOPER\Documents\Personal\Personal\Projects\vant-flow`

That project is reference context for the broader Baobab direction. It should not be edited unless explicitly requested.

## Why Baobab Exists

In tightly controlled enterprise environments such as microfinance and banking, teams often face two constraints at the same time:

- they need the development speed and flexibility of a platform like Frappe
- they cannot easily introduce external platforms that do not align with internal standards or the approved stack

Baobab exists to bridge that gap by bringing Frappe-like productivity and metadata-driven development into a Java, Spring Boot, and PostgreSQL ecosystem.

## Core Idea

Baobab treats every business document as metadata first.

A single BResource definition should describe:

- the document schema
- field types and dynamic fields
- permissions and roles
- lifecycle behavior
- service scaffolding
- API exposure
- and database structure

From that definition, Baobab should be able to generate or scaffold the supporting Java code, apply schema changes safely, and make the resource available to the server runtime with minimal handwritten plumbing.

## Current Bootstrap Status

This repository is now fully initiated as a backend-first v1 multi-module Maven project with:

- `baobab-core`: framework kernel contracts
- `baobab-server`: Spring Boot runtime host
- `baobab-apps/baobab-task`: first proof-of-concept app and metadata seed
- `.codex/skills`: project-scoped Codex skills for Baobab work
- Maven wrapper support via `mvnw` and `mvnw.cmd`
- YAML-first Spring Boot configuration through `application.yml`

The bootstrap currently proves:

- Java 17 + Maven multi-module structure
- runtime `BaseBResource` contract
- metadata models and in-memory registries
- tenant execution context foundation
- metadata-aware list query planning for physical and JSONB fields
- classpath loading of app manifests and BResource metadata
- system and schema endpoints
- green tests through the Maven wrapper

## Project Layout

```text
baobab/
├── .codex/skills/
├── baobab-core/
├── baobab-server/
├── baobab-apps/
│   └── baobab-task/
├── docs/
│   └── v1/
└── pom.xml
```

## Quick Start

Baobab targets Java 17. On Windows, point `JAVA_HOME` at a Java 17 JDK before running Maven.

```powershell
$env:JAVA_HOME='C:\Program Files\Java\jdk-17.0.3.1'
$env:Path="$env:JAVA_HOME\bin;$env:Path"
.\mvnw.cmd test
```

Run the server:

```powershell
$env:JAVA_HOME='C:\Program Files\Java\jdk-17.0.3.1'
$env:Path="$env:JAVA_HOME\bin;$env:Path"
.\mvnw.cmd -pl baobab-server spring-boot:run
```

Useful bootstrap endpoints:

- `GET /api/core/doctype/Task/schema`
- `GET /api/system/status`
- `GET /api/system/apps`

## Architectural Philosophy

Baobab is built around a few strong ideas:

### 1. Metadata-Driven, Not Hardcoded

The framework should interpret business definitions from metadata instead of requiring every screen, entity, and endpoint to be manually built from scratch.

### 2. Modular Monolith, Not Microservices

Baobab should support independent business apps such as Loans, Fleet, Tasks, or Accounts as separate modules or JARs while still deploying as one server.

### 3. Generated Core, Handwritten Extension

Generated code should never be the place where developers write business logic. Framework-owned generated artifacts and developer-owned extension points must stay distinct.

### 4. Hybrid Persistence

Baobab uses PostgreSQL with a hybrid model:

- physical columns for core fields needed for performance and querying
- a JSONB field such as `additional_data` for dynamic or custom fields

### 5. Tenant Safety by Default

Baobab is designed to be SaaS-ready and multi-tenant. Tenant isolation must not depend on developer discipline alone.

### 6. The Form Is the Source

Creating modules, BResources, fields, scripts, and customizations should all be thought of as authored structured documents, not merely handwritten backend setup.

## Recommended Initial Modules

The current repository now follows the intended early module structure:

- `baobab-parent`
- `baobab-core`
- `baobab-server`
- `baobab-task`

Later business apps can be added as separate modules.

## Suggested Build Order

The right place to start is the kernel, not the UI.

### Phase 1: Scaffolding and Kernel

Focus on:

- Maven multi-module structure
- `BaseBResource`
- metadata primitives
- tenant context
- base conventions for generated vs handwritten code

### Phase 2: Persistence Layer

Focus on:

- `BaobabDB`
- naming service
- initial PostgreSQL schema
- tenant-safe persistence patterns

### Phase 3: Generation Engine

Focus on:

- templates
- generated private models
- scaffolded public models
- service scaffolds
- Liquibase changelog generation

### Phase 4: Logic and Hooks

Focus on:

- `@BaobabHook`
- hook registration
- lifecycle events
- controlled backend method exposure

## Proof of Concept Direction

The first end-to-end proof resource is `Task`.

That proof should validate the full loop:

1. define a `Task` BResource in metadata
2. load it into the runtime registry
3. scaffold or generate the backend artifacts
4. align the backing `tabTask` schema conservatively
5. persist and query records through tenant-safe framework paths

## Architecture Guidance

The repo’s working guidance remains important:

- [docs/v1/AI-GUIDE.md](docs/v1/AI-GUIDE.md)
- [docs/ARCHITECTURE-V1.md](docs/ARCHITECTURE-V1.md)
- [docs/BACKEND-ARCHITECTURE.md](docs/BACKEND-ARCHITECTURE.md)
- [docs/BAOBAB-DB.md](docs/BAOBAB-DB.md)
- [docs/RESOURCE-MODEL-AND-API.md](docs/RESOURCE-MODEL-AND-API.md)
- [docs/SECURITY.md](docs/SECURITY.md)
- [docs/TASK-POC-FLOW.md](docs/TASK-POC-FLOW.md)

## Development Direction

The next implementation phase should stay strict about:

- test-first delivery
- tenant isolation
- metadata as source of truth
- generic framework APIs over business-specific CRUD plumbing
- conservative migration planning
- Task as the first end-to-end proof resource
