# Baobab

Baobab is a metadata-driven enterprise application framework for Java 17 and Spring Boot.
It is built for teams that want Frappe-like document ergonomics, hooks, dynamic fields, and app modularity while staying inside a Java-first stack that fits regulated environments such as banking, insurance, health, and public sector systems.

Baobab treats a business object as a `Document`, not just a table row.
Metadata defines the document shape, storage model, lifecycle behavior, and runtime contract.
The framework then turns that into generated Java classes, persistence behavior, list/query planning, hooks, realtime events, and application bootstrap.

## Why Baobab

- Metadata-first development instead of repetitive CRUD plumbing
- Hybrid storage with physical columns plus JSON payloads
- Strongly typed generated Java document classes
- Hook-driven business logic with sync and async execution
- Multi-app modular monolith architecture
- Tenant-aware runtime foundation
- Realtime publish/observe support for desk activity and backend workflows

## Core Ideas

### 1. Magic Morph

Baobab separates the document object from the translator.
`BaobabDB` is responsible for morphing database rows into strongly typed Java documents and back again.

- Physical fields map to real table columns
- Dynamic fields live in `additional_data`
- Managed `Link` relations are persisted on immutable document `id`
- `Table` relations use framework-managed child rows keyed by `parent_id`

### 2. Generation Gap

Generated framework-owned classes stay separate from developer-owned extension classes.

- `_Task`, `_Project`, `_Timesheet` are framework-owned generated models
- `Task`, `Project`, `Timesheet` are developer-facing extension points

### 3. Hooks As a First-Class Runtime

Baobab supports:

- Structured document listeners via `BaobabDocumentListener<T>`
- Annotated hooks via `@BaobabHook`
- Sync hooks that can stop the lifecycle
- Async hooks for fire-and-forget work
- Deterministic ordering
- Shared state across lifecycle phases through `HookContext`

### 4. Realtime As a Platform Service

Developers can publish realtime events through `RealtimeService`.
They can also observe those published events on the backend:

- Directly with Spring `@EventListener`
- Or through Baobab’s `BaobabRealtimeListener`

This lets a module react to published events without coupling that logic to the original service or hook.

## Repository Layout

```text
baobab/
├── baobab-core/              # Framework kernel
├── baobab-server/            # Spring Boot runtime host
├── baobab-apps/
│   └── baobab-task/          # Example Baobab app
├── docs/                     # Architecture, implementation notes, milestones
└── pom.xml                   # Multi-module Maven parent
```

## Modules

### `baobab-core`

Framework primitives and runtime behavior:

- document model
- metadata registry
- naming service
- hybrid persistence engine
- generator and migration support
- hooks
- cache contracts
- metrics
- realtime contracts

### `baobab-server`

Spring Boot host application:

- metadata bootstrap from classpath
- app manifest bootstrap
- REST endpoints
- websocket/realtime wiring
- H2/PostgreSQL datasource wiring

### `baobab-task`

Reference app used to prove the framework behavior:

- `Project -> Task` managed link relation
- `Task -> SubTaskItem[]` managed child table relation
- document listeners
- annotated hooks
- realtime publishing
- realtime listener example

## Current Status

What is working now:

- metadata bootstrap from app jars
- app bootstrap
- generated link/table contract direction
- id-based managed relations in the core query/persistence path
- document save/get/list flows
- sync and async hooks
- backend realtime publish and local observation
- document lookup by name or UUID through `DocumentService`
- naming sequence persistence support
- test suite for `baobab-core` and `baobab-task`

What is not fully automatic yet:

- business document tables are not auto-created on server startup yet
- the running server currently boots metadata and Liquibase bookkeeping, but it does not yet auto-apply generated business schema at runtime

That means the runtime host is up, the metadata APIs are live, and the framework logic is active, but schema bootstrap still needs a final startup orchestration pass.

## Quick Start

### Requirements

- Java 17
- Maven Wrapper

### Run Tests

http://localhost:8080/swagger-ui/index.html

```powershell
$env:JAVA_HOME='C:\Users\DEVELOPER\.jdks\corretto-17.0.5'
$env:Path="$env:JAVA_HOME\bin;$env:Path"
.\mvnw.cmd -pl baobab-apps/baobab-task -am test
```

### Build Everything

```powershell
$env:JAVA_HOME='C:\Users\DEVELOPER\.jdks\corretto-17.0.5'
$env:Path="$env:JAVA_HOME\bin;$env:Path"
.\mvnw.cmd -pl baobab-server -am -DskipTests install
```

### Run The Server

```powershell
$env:JAVA_HOME='C:\Users\DEVELOPER\.jdks\corretto-17.0.5'
$env:Path="$env:JAVA_HOME\bin;$env:Path"
cd baobab-server
..\mvnw.cmd spring-boot:run
```

Or run the packaged jar:

```powershell
$env:JAVA_HOME='C:\Users\DEVELOPER\.jdks\corretto-17.0.5'
$env:Path="$env:JAVA_HOME\bin;$env:Path"
java -jar .\baobab-server\target\baobab-server-0.1.0-SNAPSHOT.jar
```

## Verified Runtime Endpoints

These endpoints were verified against a real local server run:

- `GET /api/system/status`
- `GET /api/system/apps`
- `GET /api/core/document/Task/schema`

Example runtime status currently reports:

- loaded app: `task`
- loaded documents: `BackgroundJob`, `Comment`, `File`, `Project`, `Role`, `Role Permission`, `SubTaskItem`, `Task`, `Timesheet`, `Version`, `WorkflowAction`

## Example App Highlights

The task app demonstrates the intended Baobab flow.

### Relations

- `Project.task` is a managed link stored on `Task.id`
- `Task.sub_task_items` is a managed child table stored on `parent_id`

### Hooks

- `ProjectDocumentListener`
- `TaskDocumentListener`
- `ProjectHooks`
- `TimesheetHooks`

### Realtime

- services publish through `RealtimeService`
- `TaskRealtimeActivityListener` shows backend observation of published realtime events

## Persistence Model

Baobab uses a hybrid persistence model:

- real columns for query-critical fields
- `additional_data` for flexible/dynamic fields

Managed relations follow these rules:

- `Link` fields reference immutable document `id`
- `Table` child rows carry `parent_id`, `parenttype`, `parentfield`, `idx`
- related helper documents such as `Comment`, `File`, `WorkflowAction`, and `Version` reference parent document `id`

## Hook Order

The current lifecycle precedence is:

1. framework/system lifecycle logic
2. `BaobabDocumentListener<T>`
3. annotated `@BaobabHook`

Within each layer, explicit order values are honored.
Sync hooks can block the lifecycle.
Async hooks are dispatched without holding the main lifecycle hostage.

## Realtime Observation

Developers can react to published realtime events in two ways:

### Spring-native

```java
@EventListener
public void onRealtime(BaobabRealtimePublishedEvent event) {
    // custom logic
}
```

### Baobab-native

```java
@Component
public class MyRealtimeListener implements BaobabRealtimeListener {
    @Override
    public boolean supports(BaobabRealtimePublishedEvent event) {
        return "task.completed".equals(event.message().category());
    }

    @Override
    public void onPublished(BaobabRealtimePublishedEvent event) {
        // custom logic
    }
}
```

## Documentation

Important project references live under `docs/`, especially:

- `docs/impl/baobab-db-relations.md`
- `docs/impl/db-relations-2.md`
- `docs/impl/dynamic-class-gen.md`
- `docs/hooks-101.md`
- `docs/code-samples/hook-management.md`
- `docs/gemini-jot/milestones/realtime-websocket.md`

## Roadmap Direction

Near-term work that still matters:

- runtime schema application on startup
- richer CRUD/API surface on the server
- frontend-facing client contracts and SDK guidance
- Baobab CLI for app scaffolding, runtime operations, and backups
- broader persistence-adapter examples beyond framework JDBC

## Contributing

Baobab is still in the building stage.
The project is moving quickly, so the right contribution style is:

- keep changes metadata-aware
- prefer framework-level correctness over shortcuts
- keep generated and developer-owned code separate
- preserve tenant safety
- test changes as part of the same delivery

## License

License details have not been finalized yet.
