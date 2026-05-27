## Guide Only

To build the **Baobab Ecosystem** as an enterprise-grade, Frappe-inspired framework, you need an architecture that supports a **Modular Monolith** backend and a **Metadata-Driven** frontend.

The best way to organize this is through a **Monorepo** pattern. This keeps your framework code, your business apps, and your frontend client strictly version-aligned while allowing them to build and deploy independently or as a single unit.

Here is the comprehensive architecture and project scaffolding for the Baobab ecosystem.

---

### 1. The Ecosystem High-Level Architecture

The ecosystem is divided into four main domains:

1. **Baobab CLI (`baobab-cli`):** The developer tool used locally to scaffold new apps, clear caches, and sync metadata to the filesystem.
2. **Baobab Core (`baobab-core`):** The framework engine. It knows *nothing* about business logic (no invoices, no vehicles). It only knows how to parse JSON, enforce multi-tenancy, execute hooks, and talk to the database.
3. **Baobab Apps (`/apps`):** The business modules (e.g., `fleet`, `accounts`). They depend on `baobab-core` but are decoupled from each other.
4. **Baobab Desk (`baobab-frontend`):** The Angular application powered by **Vant-Flow**. It dynamically renders the UI based on the metadata served by the backend.

---

### 2. The Monorepo Scaffolding (Directory Tree)

Here is the exact folder structure you should use for your Git repository. We will assume **Maven** for the backend (standard in enterprise Java) and **Angular CLI** for the frontend.

```text
baobab-ecosystem/
│
├── .git/
├── docker-compose.yml             # Local dev environment (Postgres, Redis)
├── README.md
│
├── baobab-cli/                    # (Optional: Python script)
│   └── bin/baobab                 # Commands: new-app, new-site, build
│
├── baobab-frontend/               # --- THE ANGULAR CLIENT with VANT-FLOW ---
│   ├── angular.json
│   ├── package.json
│   ├── src/
│   │   ├── app/
│   │   │   ├── core/              # Auth, Interceptors, baobab.js bridge
│   │   │   ├── studio/            # VfBuilder (The DocType Designer)
│   │   │   └── desk/              # VfRenderer (Dynamic Form & List Views)
│   │   └── assets/
│   │
├── baobab-backend/                # --- THE SPRING BOOT BACKEND ---
│   ├── pom.xml                    # Root POM (Manages versions for all modules)
│   │
│   ├── baobab-core/               # ⚙️ THE FRAMEWORK ENGINE
│   │   ├── pom.xml
│   │   └── src/main/java/com/baobab/core/
│   │       ├── api/               # BaobabResourceController (Generic REST)
│   │       ├── db/                # BaobabDB (Postgres JSONB Wrapper)
│   │       ├── hooks/             # @BaobabHook & HookManager
│   │       ├── metadata/          # BaobabDocRegistry & DocType Parser
│   │       └── security/          # TenantContext, API Filters, RBAC
│   │
│   └── apps/                      # 📦 THE BUSINESS MODULES
│       ├── baobab-erp/            # Core standard ERP features (Users, Roles)
│       │   ├── pom.xml
│       │   ├── baobab-app.json    # App Manifest
│       │   └── src/main/java/...
│       │
│       └── fleet-management/      # Custom App Example
│           ├── pom.xml
│           ├── baobab-app.json
│           ├── doctypes/          # JSON Schemas (Vehicle.json, etc.)
│           │   └── Vehicle.json
│           └── src/main/java/com/baobab/fleet/
│               ├── hooks/         # Listens to core events
│               └── tasks/         # Tenant-aware Schedulers

```

---

### 3. Deep Dive: Backend Architecture Layers

Within the `baobab-backend`, the flow of data is strictly managed to ensure the "Modular Monolith" rules are respected.

#### A. The API Gateway Layer

* **Component:** `BaobabResourceController`
* **Role:** Exposes `/api/resource/{doctype}` and `/api/method/{bean}/{method}`.
* **Rule:** Business apps *never* write their own `@RestController` classes unless integrating with a highly specific external webhook (like Stripe/Zimswitch).

#### B. The Context & Security Layer

* **Component:** `TenantFilter`, `APIKeyFilter`, `BaobabPermissionEvaluator`.
* **Role:** Extracts the token/key, looks up the tenant, and populates the `TenantContext` (ThreadLocal).
* **Rule:** Request fails immediately if no valid tenant context can be established.

#### C. The Execution Engine Layer

* **Component:** `BaseService`, `BaobabMethodDispatcher`.
* **Role:** Validates incoming payloads against the `BaobabDocRegistry` (which caches the Vant-Flow schemas). Triggers `BEFORE_SAVE` and `AFTER_SAVE` events via the `HookManager`.

#### D. The Data Access Layer

* **Component:** `BaobabDB`, `MigrationService`.
* **Role:** The Migration Service handles `CREATE/ALTER TABLE` based on JSON diffs. `BaobabDB` builds SQL strings, forces `WHERE tenant_id = ?`, handles JSONB extraction, and executes via `JdbcTemplate`.

---

### 4. Deep Dive: Frontend Architecture Layers

The `baobab-frontend` (Angular + Vant-Flow) acts as a dumb terminal with a smart rendering engine.

#### A. The Routing Layer

* All routes are dynamic: `/app/:doctype` (List View) and `/app/:doctype/:name` (Form View).

#### B. The Script Bridge (`window.baobab`)

* To mimic Frappe, you must inject a global JavaScript object into the Angular environment.
* When Vant-Flow renders a form, it executes the DocType's `client_script`. This script uses `baobab.frm.set_value()` or `baobab.call()`. The Angular app must intercept these global calls and map them to standard Angular HTTP services and state updates.

#### C. The Component Registry

* Vant-Flow acts as a mapping engine. When the backend JSON says `"fieldtype": "Link"`, Vant-Flow renders an Angular `<baobab-link-field>` component which automatically handles typeahead searching against the `/api/resource/` endpoint.

---

### 5. Deployment Architecture (Production)

When deploying to a bank's infrastructure, the Modular Monolith shines. You compile everything into a single Fat JAR, making deployment incredibly simple.

1. **Build Phase:**
* `npm run build` generates static Angular files.
* Maven copies these files into `baobab-backend/src/main/resources/static`.
* `mvn clean package` outputs a single `baobab-server-1.0.jar`.


2. **Infrastructure (bare linux ubuntu):**
* **Load Balancer (Nginx):** Terminates SSL, handles static asset caching.
* **App Nodes (Spring Boot):** You can run 3-5 instances of `baobab-server-1.0.jar` behind the load balancer. Because sessions are stateless (JWT/API Keys) and caching is centralized, the monolith scales horizontally perfectly.
* **Cache (Redis/Caffeine):** Stores the DocType schemas, user sessions, and RBAC permissions. Crucial for performance.
* **Database (PostgreSQL):** A single robust Postgres cluster. The data is partitioned logically by `tenant_id` and physically accelerated via `GIN` indexes on the JSONB columns.
