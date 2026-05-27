To keep the **Baobab Framework** lightweight and true to its Frappe-inspired roots, it must avoid the bloat of traditional Java Enterprise architectures (like heavy JPA/Hibernate entity graphs). Instead, it relies on a handful of highly optimized, decoupled core services.

Here is the breakdown of the essential core services, how they communicate, and detailed lifecycle diagrams for your requested flows.

---

### Part 1: The Lightweight Core Services

To operate, Baobab only strictly needs these **5 core pillars**:

1. **`BaobabDocRegistry` (The Brain):** An in-memory cache (Caffeine/Redis) that stores the parsed JSON schemas (DocTypes). No component talks to the DB for schema info; they ask the Registry.
2. **`BaobabDB` (The Muscle):** A lightweight wrapper around Spring's `JdbcTemplate`. It handles physical columns, extracts dynamic fields from the `JSONB additional_data` column, and **force-injects** the `tenant_id` into every SQL query.
3. **`BaobabResourceController` (The Gateway):** A single generic REST controller (`/api/resource/{doctype}`) that handles 95% of all inbound API traffic, routing it dynamically based on the schema.
4. **`HookManager` (The Nervous System):** An event bus that scans for `@BaobabHook` annotations on startup. It allows modules to react to each other without compile-time dependencies.
5. **`TenantContext` (The Boundary):** A `ThreadLocal` storage utility that holds the current user's Tenant ID and Role for the duration of a request, ensuring absolute data isolation.

### Part 2: How Components Communicate

Components in Baobab communicate via two primary channels to maintain loose coupling:

* **Synchronous Inter-Module (RMI):** If Module A needs Module B to calculate something, it uses the `BaobabMethodController` (or internal bean lookup) to call an explicitly exposed `@BaobabExpose` method.
* **Asynchronous / Event-Driven (Hooks):** Module A simply broadcasts its lifecycle events (e.g., `Vehicle Created`). Module B listens via `@BaobabHook` and reacts (e.g., creating an Accounting Asset). Module A doesn't even know Module B exists.

---

### Part 3: Process Flows & Lifecycles (A to Z)

Here are the detailed lifecycles for your 8 requested scenarios.

#### 1. The Inner Workings of Baobab (Macro Architecture)

This illustrates how a request from Vant-Flow (Angular) hits the Spring Boot monolith and translates into a database query.

```mermaid
graph TD
    Client[Vant-Flow / Client] -->|REST Request| API[BaobabResourceController]
    API --> Security[Security Filter / TenantContext]
    Security --> BaseService[BaseService]
    
    BaseService -->|1. Request Schema| Registry[(BaobabDocRegistry)]
    Registry -.->|Returns JSON Meta| BaseService
    
    BaseService -->|2. Fire Events| HookManager[HookManager]
    HookManager -.->|Triggers Modules| Modules[Custom Java Modules]
    
    BaseService -->|3. Query Data| DBService[BaobabDB]
    DBService -->|Auto-Inject Tenant ID| DB[(PostgreSQL + JSONB)]

```

#### 2. How Permissions are Evaluated

Permissions are not hardcoded. They are checked dynamically against the DocType schema and the user's role before the controller even touches the service layer.

```mermaid
sequenceDiagram
    participant User
    participant Filter as Security Filter
    participant Ctrl as BaobabResourceController
    participant Eval as BaobabPermissionEvaluator
    participant Cache as Redis/Caffeine Cache

    User->>Filter: POST /api/resource/Invoice (Token)
    Filter->>Filter: Extract Role & Tenant (ThreadLocal)
    Filter->>Ctrl: Forward Request
    Ctrl->>Eval: @PreAuthorize("hasAccess('Invoice', 'WRITE')")
    Eval->>Cache: Get Permissions for (Tenant + Role + Invoice)
    alt In Cache
        Cache-->>Eval: Return ACL Map
    else Cache Miss
        Cache->>DB: SELECT * FROM baobab_permission...
        DB-->>Cache: Return & Store ACL
        Cache-->>Eval: Return ACL Map
    end
    
    alt Allowed
        Eval-->>Ctrl: true
        Ctrl->>Service: Proceed with Save
    else Denied
        Eval-->>User: 403 Forbidden
    end

```

#### 3. How a REST Controller Request Moves (The CRUD Lifecycle)

When saving a new document, the framework orchestrates naming, validation, and database storage dynamically.

```mermaid
sequenceDiagram
    participant Client
    participant Ctrl as ResourceController
    participant Svc as BaseService
    participant Hooks as HookManager
    participant DB as BaobabDB

    Client->>Ctrl: POST /api/resource/Task {data}
    Ctrl->>Svc: save(Task)
    Svc->>Svc: Generate ID (NamingService)
    Svc->>Hooks: trigger(BEFORE_VALIDATE)
    Svc->>Svc: Validate Mandatory Fields (via Registry)
    Svc->>Hooks: trigger(BEFORE_SAVE)
    
    Svc->>DB: sql(INSERT INTO tabTask...)
    Note right of DB: BaobabDB maps physical columns<br/>and packs the rest into JSONB
    
    Svc->>Hooks: trigger(AFTER_SAVE)
    Svc-->>Ctrl: return saved document
    Ctrl-->>Client: 200 OK + JSON

```

#### 4. How a New Module is Scaffolded & Loaded

Modules are detected dynamically at startup. No manual Spring configuration is needed to wire them up.

```mermaid
stateDiagram-v2
    [*] --> Startup: Spring Boot Starts
    Startup --> AppLoader: Scan Classpath
    
    state AppLoader {
        [*] --> FindManifests: Find baobab-app.json
        FindManifests --> RegisterApp: Register into AppRegistry
        RegisterApp --> ScanBeans: Find @Service, @BaobabHook
    }
    
    AppLoader --> MigrationSvc: Apps Loaded
    
    state MigrationSvc {
        [*] --> CompareSchemas: Read DocType JSONs
        CompareSchemas --> RunDDL: Generate CREATE/ALTER TABLE
        RunDDL --> CacheMeta: Warm up DocRegistry Cache
    }
    
    MigrationSvc --> Ready: Server Ready

```

#### 5. How Module A Talks to Module B (Real-World Use Case)

**Scenario:** The `Fleet` module creates a Vehicle. The `Accounts` module must automatically create a Fixed Asset. They do not import each other's classes.

```mermaid
sequenceDiagram
    participant Fleet as FleetService (Module A)
    participant Bus as HookManager
    participant Acct as AccountsHook (Module B)
    participant DB as BaobabDB

    Fleet->>DB: Save Vehicle (VHL-001)
    Fleet->>Bus: execute("Vehicle", AFTER_SAVE, doc)
    
    Note over Bus,Acct: HookManager finds @BaobabHook<br/>for Vehicle in Accounts Module
    
    Bus->>Acct: createAssetForVehicle(doc)
    Acct->>Acct: Extract Purchase Price & Date
    Acct->>DB: Save Asset (AST-001) linked to VHL-001

```

#### 6. How Tenant ID Works (REST, API Key, Desk)

Tenant isolation must be foolproof. Whether the request comes from a browser session or an IoT device API Key, the `TenantContext` standardizes it for the database layer.

```mermaid
graph TD
    Req1[Browser / Vant-Flow] -->|JWT / Session Cookie| F1[Auth Filter]
    Req2[External System] -->|X-Baobab-API-Key| F2[API Key Filter]
    
    F1 --> Extract1[Extract Tenant ID from Token]
    F2 --> Extract2[Lookup Tenant ID in DB via Key]
    
    Extract1 --> TC[TenantContext]
    Extract2 --> TC
    
    TC -->|ThreadLocal Context| BaseService
    BaseService --> BaobabDB
    
    BaobabDB -->|JSQLParser Interceptor| SQL[Inject: 'WHERE tenant_id = ?']
    SQL --> DB[(Postgres)]

```

#### 7. How Report Fetching with Filters is Handled

When the frontend requests a list view, the backend must seamlessly query both standard SQL columns and the `JSONB` document based on the metadata.

```mermaid
sequenceDiagram
    participant UI as Vant-Flow
    participant Ctrl as ResourceController
    participant DB as BaobabDB
    participant PG as PostgreSQL

    UI->>Ctrl: GET /api/resource/Employee?department=IT&shoe_size=10
    Ctrl->>DB: getList("Employee", filters)
    
    Note over DB: 'department' is a physical column.<br/>'shoe_size' is dynamic (JSONB).
    
    DB->>DB: Build Query
    Note over DB: SELECT * FROM tabEmployee<br/>WHERE department = 'IT'<br/>AND additional_data->>'shoe_size' = '10'<br/>AND tenant_id = 'org-1'
    
    DB->>PG: Execute SQL
    PG-->>DB: Result Set
    DB-->>Ctrl: List<Map>
    Ctrl-->>UI: 200 OK + JSON List

```

#### 8. The Document Lifecycle (Hooks)

This is the standard execution path for a document undergoing an update or creation. Developers can hook into any of these stages using annotations.

```mermaid
stateDiagram-v2
    [*] --> before_validate: Client sends POST/PUT
    before_validate --> validate: Type Checks & Mandatory
    
    validate --> before_save: Pre-DB logic
    
    state DB_Transaction {
        before_save --> INSERT_UPDATE
        INSERT_UPDATE --> after_save
    }
    
    after_save --> on_submit: If docstatus == 1 (Submitted)
    on_submit --> [*]: Return to Client
    
    %% Error Paths
    validate --> Error: Validation Fails
    INSERT_UPDATE --> Rollback: DB Error
    Error --> [*]
    Rollback --> [*]

```