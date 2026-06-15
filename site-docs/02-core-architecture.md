# Core Architecture

Baobab is split into clear layers.

## Modules

### `baobab-core`

Owns framework contracts and runtime rules:

- document base classes
- metadata models and registries
- persistence engine
- hook system
- naming logic
- caches
- exceptions
- realtime contracts

### `baobab-server`

Owns host concerns:

- Spring Boot application
- REST controllers
- WebSocket configuration
- bootstrap runners
- runtime workspace discovery
- authoring persistence
- H2 console and OpenAPI exposure

### `baobab-apps/*`

Own app-specific business code:

- document custom classes
- services
- hooks
- app manifests
- app metadata
- app authoring schemas
- app changelogs

## Request flow

```mermaid
sequenceDiagram
    participant Client
    participant API as REST API
    participant DS as DocumentService
    participant HM as HookManager
    participant DB as BaobabDB

    Client->>API: POST /api/document/Loan
    API->>DS: insert or save
    DS->>HM: BEFORE_VALIDATE
    DS->>HM: BEFORE_SAVE
    DS->>DB: write columns and JSON payload
    DB-->>DS: persisted document
    DS->>HM: AFTER_SAVE
    HM-->>DS: async hooks dispatched if configured
    DS-->>API: typed saved document
    API-->>Client: JSON response
```

## Key design rules

- Metadata is the source of truth
- Generated classes follow metadata
- Runtime schema follows metadata
- Standard fetch and save APIs always run the framework lifecycle
- Advanced escape hatches are explicit, not the default path

## Why this shape works

- It keeps the framework predictable
- It avoids hardcoded table-by-table business plumbing
- It lets apps extend behavior without patching core code
- It makes startup authoritative instead of relying on manual developer steps

