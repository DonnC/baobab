# Baobab

**Build document-centric business applications from metadata with Java, Spring Boot, Angular, and [Vant Flow](https://github.com/DonnC/vant-flow).**

<p align="center">
  <a href="https://openjdk.org/projects/jdk/17/"><img alt="Java 17" src="https://img.shields.io/badge/Java-17-ED8B00?logo=openjdk&logoColor=white"></a>
  <a href="https://spring.io/projects/spring-boot"><img alt="Spring Boot 3.3" src="https://img.shields.io/badge/Spring_Boot-3.3-6DB33F?logo=springboot&logoColor=white"></a>
  <a href="https://angular.dev/"><img alt="Angular 20" src="https://img.shields.io/badge/Angular-20-DD0031?logo=angular&logoColor=white"></a>
  <a href="./LICENSE"><img alt="License: MIT" src="https://img.shields.io/badge/License-MIT-blue.svg"></a>
</p>

Baobab turns a document definition into the infrastructure an internal system usually repeats by hand: storage, generated Java classes, generic APIs, lifecycle hooks, migrations, and a runtime Angular desk.

It is a foundation for internal business applications, not an ERP product or a port of Frappe. It borrows useful document-driven ideas while taking its own Java-first direction. Python powers the operator CLI; Angular powers the desk.

## Start here

The docs.page site is configured by [docs.json](./docs.json), with reader guides in
[docs/](./docs/index.mdx). Once published from this public repository, its address is
[docs.page/DonnC/baobab-erp](https://docs.page/DonnC/baobab-erp).

For the shortest source-development path, install Java 17, Python 3.10+ and a
compatible Node/npm, then run `python baobab.py up` from this checkout. Open
`http://127.0.0.1:4200/login`. A fresh trusted local installation uses workspace
`default`, `developer@baobab.local` / `developer-secret`; packaged installs use
their installer-chosen passwords instead. Follow the [quickstart](./docs/start/quickstart.mdx).

WSL is an [optional local packaged-deployment rehearsal](./docs/start/wsl.mdx),
not a prerequisite for this quickstart. Previous engineering and release runbooks
are preserved under `site-docs/`, including the moved `site-docs/docs/` directory.
See [documentation preview and publishing](./docs/reference/documentation.mdx).

Status: active development. The desk uses API-backed login with configurable authentication providers, rate limiting and optional shared JDBC sessions. The deployment wizard initializes chosen local passwords for the two initial accounts; custom authentication remains supported. See [authentication](./site-docs/docs/AUTHENTICATION.md) and [the framework assessment and release gates](./site-docs/docs/FRAMEWORK-REVIEW.md) before deploying.

Production deployment uses [compiled releases](./site-docs/docs/PRODUCTION-RELEASES.md): app JARs, built portals and runtime resources, installed by the CLI without a source checkout or frontend build tools. Developer source packages remain a separate workflow.

Existing PostgreSQL installations now use [guarded additive upgrades and matched recovery](./site-docs/docs/DATA-SAFE-UPGRADES.md): exact artifact contracts, verified backup restoration, isolated candidate startup and existing-data comparison before releasing maintenance. Ordinary setup/install cannot overwrite an existing release. H2 upgrades and data-transforming/destructive migrations are intentionally blocked; this is not an arbitrary-version or zero-data-loss guarantee.

For a fresh Linux server, run the companion installer against the received framework ZIP. The wizard sets up the service account, CLI, compiled framework and Desk, persistent database configuration and initial local passwords—with **no custom apps**. It starts Baobab under `/baobab` and supplies an Nginx include without overwriting your existing proxy. See [fresh WSL/Linux installation](./site-docs/docs/FRAMEWORK-ONLY-INSTALLATION.md), then [separate custom app management](./site-docs/docs/CUSTOM-APP-MANAGEMENT.md).

To try the packaged release on Ubuntu in WSL first, use [the local Java 17/H2 guide](./site-docs/docs/WSL-UBUNTU-H2-LOCAL-TESTING.md): no PostgreSQL, Nginx or systemd setup is required for its non-root CLI-managed runtime.

![A Project document rendered in Baobab Desk with version activity and a custom HTML field](./screenshots/document-view.png)

## What You Get

| Capability | What Baobab provides |
|---|---|
| Document contract | Metadata for fields, naming, tenancy, relations, list views, and storage |
| Angular UI | Visual authoring and runtime rendering through Vant Flow |
| Java model | Generated framework-owned base class plus a developer-owned extension class |
| Persistence | Physical columns for query-heavy fields and JSON for evolving fields |
| Runtime | Generic CRUD APIs, files, permissions, realtime events, and WebSocket support |
| Lifecycle | Ordered synchronous and asynchronous hooks around validation and persistence |
| App delivery | CLI scaffolding, packaging, installation, migrations, backup, and engine control |
| AI contract | Optional Vant Flow MCP tooling works with explicit form schemas instead of UI guesswork |

## Everything Is a Document

Independent Angular portals can be developed locally and shipped under a chosen URL prefix without using desk forms. New portals use Tailwind v4 and the framework-owned [`@baobab/portal-sdk`](./baobab-portal-sdk/README.md) package, not copied API-client files. The CLI provides `portal create`, `configure`, `install`, `dev`, `test`, `sdk-test`, `build`, `register` and `stage`; portal files are public browser assets, while business APIs retain their authorization. Setup builds installed Angular portals before Java packaging. Deployed portals are served by Baobab's main Spring server; the Angular dev server is optional hot-reload tooling, not another production service. See [portals and production adoption boundaries](./site-docs/docs/PORTALS.md).

Task is a separately installed custom app. After explicitly installing it, **Task Operations**, its independent Angular + Tailwind delivery workspace, is hosted by Baobab at `http://127.0.0.1:8080/task-portal/`. The core installation does not contain this app or portal. See [custom app management](./docs/operate/apps.mdx) and the [fresh WSL/Linux guide](./site-docs/docs/FRAMEWORK-ONLY-INSTALLATION.md) for installation, backup, removal and guarded updates.

In Baobab, `Project`, `Task`, `User`, `File`, and `Comment` are all documents.

A document is the framework contract for a business object. It defines the fields, naming rules, storage strategy, lifecycle hooks, generated Java model, runtime form, and default REST surface.

The `Project` document from the reference Task app shows the core idea.

<table>
  <thead>
    <tr>
      <th width="16%">Baobab artifact</th>
      <th width="20%">What it is</th>
      <th width="28%">What Baobab handles</th>
      <th width="36%">Project document example</th>
    </tr>
  </thead>
  <tbody>
    <tr>
      <td><strong>Document JSON schema</strong></td>
      <td>The authored contract for the document.</td>
      <td>Baobab persists the full Vant Flow definition, extracts backend metadata, and keeps it as the source of truth.</td>
      <td><pre><code>{
  "name": "Project",
  "module": "Task",
  "sections": [{
    "label": "Main",
    "columns": [{
      "fields": [
        { "fieldname": "project_name", "fieldtype": "Data", "mandatory": true },
        { "fieldname": "status", "fieldtype": "Select" },
        { "fieldname": "start_date", "fieldtype": "Date" }
      ]
    }]
  }]
}</code></pre></td>
    </tr>
    <tr>
      <td><strong>Generated private class</strong></td>
      <td>The framework-owned Java base class.</td>
      <td>Baobab regenerates it safely when the schema changes, including field accessors and JSON-backed reads.</td>
      <td><pre><code>public abstract class _Project
        extends BaobabDocument {
    private String projectName;
    private String status;

    public LocalDate getStartDate() {
        return readDataValue("start_date", LocalDate.class);
    }
}</code></pre></td>
    </tr>
    <tr>
      <td><strong>Developer public class</strong></td>
      <td>The extension point for domain behavior.</td>
      <td>Baobab keeps this class developer-owned so regeneration does not overwrite custom logic.</td>
      <td><pre><code>public class Project extends _Project {
    // Domain rules live here.
}</code></pre></td>
    </tr>
    <tr>
      <td><strong>Default REST API</strong></td>
      <td>The generic runtime API exposed for every document.</td>
      <td>Baobab gives the document a default CRUD surface without a document-specific controller.</td>
      <td><pre><code>curl -u developer-client:developer-secret \
  -H "X-Baobab-Tenant: tenant-alpha" \
  -H "Content-Type: application/json" \
  -d '{
    "project_name": "Core Platform",
    "status": "Planning",
    "start_date": "2026-07-21"
  }' \
  http://localhost:8080/api/document/Project</code></pre></td>
    </tr>
  </tbody>
</table>

Baobab also scaffolds a `ProjectService` class for document-specific business methods while the generic document API remains available.

## Architecture: From Definition to Running Application

```mermaid
flowchart TB
    subgraph DEV["Development workspace - source controlled in Git"]
        CLI["Python CLI: scaffold app and register portals"] --> APP["App manifest and document definitions"]
        VANT["Desk / Vant Flow authoring"] --> AUTHOR["Authoring save"]
        APP --> AUTHOR
        AUTHOR --> UI["Persist full Vant form schema"]
        AUTHOR --> META["Extract backend document metadata"]
        META --> JAVA["Generate Java base models and service scaffold"]
        META --> DDL["Generate new Liquibase migrations"]
        AUTHOR --> SYNC["Synchronize development runtime schema"]
        CUSTOM["Developer-owned Java rules, hooks and APIs"] --> BUILD
        PORTAL["Custom Angular + Tailwind portal source"] --> FRONT["Build portal with shared portal SDK"]
        UI --> BUILD["CLI release build: frontend and Maven"]
        META --> BUILD
        JAVA --> BUILD
        DDL --> BUILD
        FRONT --> BUILD
    end

    subgraph DELIVERY["Compiled delivery - no source checkout on production"]
        BUILD --> PKG["Per-app release: app JAR, optional dependency JARs,<br/>compiled portals, manifests, metadata and migrations"]
        FRAME["Framework release: server JAR and compiled Desk"] --> INSTALL["CLI: verify inventory and checksums, install, restart"]
        PKG --> INSTALL
        INSTALL --> STATE["Installed-app state and separate app directories"]
    end

    subgraph HOST["One Baobab Spring Boot host - multiple trusted apps"]
        STATE --> BOOT["Startup: discover apps and register Spring components"]
        BOOT --> SCHEMA["Prepare framework schema and replay app migrations in install order"]
        BOOT --> REG["Register document metadata, services and hooks"]
        BOOT --> STATIC["Serve compiled Desk and app portal prefixes"]
        SCHEMA --> DB[("H2 for evaluation / PostgreSQL for deployment")]
        REG --> CORE["Baobab core: document lifecycle, relations, naming and persistence"]
        CORE --> DB
        CORE --> EFFECTS["Configured audit/version listeners, async hooks and realtime"]
    end

    BROWSER["Desk and custom portal users"] --> STATIC
    STATIC --> CALLS["Portal SDK / Desk API calls"]
    EXTERNAL["External REST clients"] --> SECURITY
    CALLS --> SECURITY["Spring Security: authentication, tenant context,<br/>roles and document permissions"]
    SECURITY --> API["Generic document REST APIs / app-specific endpoints"]
    API --> CORE
    SERVICES["Internal app services"] --> CORE
```

The framework connects three distinct concerns: **define and build in development, install compiled releases, execute through a shared runtime**. It does not require every application to use generated screens or every operation to use generic CRUD.

### How the pieces connect

| Process | What happens | Important boundary |
|---|---|---|
| Document and form generation | Authoring persists the complete Vant schema and extracts backend metadata for fields, storage, naming and relations. Java generation separates framework-owned base models from developer-owned extensions. | A form layout and a database contract are related, but not interchangeable. Custom portal screens need not use Vant. |
| Automatic database preparation | Development authoring synchronizes runtime schema and writes new Liquibase changes. Startup prepares framework-managed schema and replays installed app migrations in install order. | Schema changes must be reviewed and shipped; production is not an unrestricted live database designer. Restoring an older JAR does not reverse executed migrations. |
| Portal generation and hosting | The CLI scaffolds an independent Angular + Tailwind app, connects the shared SDK, builds it, and registers its URL prefix. Spring serves the compiled assets alongside the API. | Scaffolding is not automatic generation of a complete business portal. No Angular dev server or Node runtime is needed in production. |
| Security and access | Human authentication can use Spring, a custom provider or the built-in identity-API adapter. Providers return a uniform user with extensible metadata. Request wiring resolves actor/tenant; protected document endpoints enforce permissions. External clients use configured API credentials. | Public portal assets do not make business APIs public. Custom endpoints and internal/raw persistence code must explicitly preserve the appropriate security guarantees. |
| App installation and upgrades | The CLI validates compiled release inventories/checksums, installs apps in separate directories, records install order, and restarts the runtime. Startup registers app components and rediscovers resources. | Apps share the JVM and framework services; they are trusted code, not sandboxed plugins or independent microservices. Installation is restart-based, not zero-downtime hot replacement. |
| Document execution | Framework saves prepare identity and naming, load prior state when needed, validate, run ordered hooks, persist through the document adapter, and update caches. Audit/version and notification behavior comes from configured listeners and hooks. | Direct SQL can be faster because it skips framework work. It does not automatically retain permissions, hooks, validation, versioning or cache consistency. |

Authentication includes login rate limiting and optional shared JDBC session storage; this is not a claim of blanket rate limiting for every app API. The portal SDK keeps browser bearer credentials in memory and attaches the tenant header, but the backend remains the authority. See [authentication](./site-docs/docs/AUTHENTICATION.md) and [call-path tradeoffs](./tests/load/CALL-PATHS.md).

### Many custom apps, one runtime

Each app brings its own business classes, document contracts, migrations and optional portals. The installed-app registrar loads compiled app JARs and their `lib/` dependencies and registers eligible Spring components. Resource loaders read deployed metadata and authoring descriptors; migration bootstrap uses the recorded install order. The portal registry mounts each app's built frontend under its registered prefix, with `/desk-ui/` reserved for the framework Desk.

An illustrative production layout is:

```text
BaobabRuntime/
|-- runtime/
|   |-- server.jar
|   `-- desk/                        # compiled framework Angular UI
|-- baobab-apps/
|   |-- task/                        # illustrative app directory
|   |   |-- app.jar
|   |   |-- lib/                     # optional runtime dependencies
|   |   |-- baobab-app.json
|   |   |-- baobab/                  # metadata, authoring, portal registry/assets
|   |   `-- db/changelog/updates/
|   `-- another-app/                 # same compiled release contract
`-- .baobab/
    |-- installed-apps.json
    |-- production.properties
    `-- releases/                    # retained previous artifacts
```

App directories use their artifact IDs; the tree illustrates the structure rather than exact names. Database, uploaded files and configuration survive app installation. Checksums detect package corruption, not publisher authenticity. Shared JVM/classpath and database resources mean dependency compatibility, naming collisions, slow hooks and expensive queries can affect other apps: **multiple-app support is not process isolation or proof of capacity**. Keep independent services external when separate scaling or failure isolation matters, and integrate through APIs.

Vant builder/renderer components are reusable Angular library components, but the Desk's Baobab-specific wrapper is not yet a supported portal UI package. The shared portal SDK is reusable today; extending it requires rebuilding deployed portal bundles. See [portal integration](./site-docs/docs/PORTALS.md), [the SDK](./baobab-portal-sdk/README.md) and [compiled production releases](./site-docs/docs/PRODUCTION-RELEASES.md).

## Runtime Proof

<table>
  <tr>
    <td width="50%"><img src="./screenshots/module-doc-list.png" alt="Metadata-driven Project list view with filters and configurable columns"></td>
    <td width="50%"><img src="./screenshots/client-script.png" alt="Baobab client-script editor with document fields and version diffs"></td>
  </tr>
  <tr>
    <td align="center"><strong>Generated list experience</strong></td>
    <td align="center"><strong>Runtime form scripting</strong></td>
  </tr>
</table>

The same document contract supports authored forms, list views, files, links, audit history, client scripts, and runtime APIs.

## Lifecycle Hooks

The save path is deterministic:

```mermaid
flowchart LR
    A["BEFORE_VALIDATE"] --> B["Validation"]
    B --> C["BEFORE_SAVE"]
    C --> D["Persistence"]
    D --> E["AFTER_SAVE"]
    E --> F["Async side effects"]
```

Use synchronous hooks to protect the transaction and asynchronous hooks for notifications, realtime updates, and other side effects.

```java
@BaobabHook(
    resource = "Project",
    event = HookEvent.AFTER_SAVE,
    mode = HookExecutionMode.ASYNC,
    order = 50
)
public void publishProjectActivity(Project project, HookContext context) {
    realtimeService.publish(/* project.saved event */);
}
```

## Quick Start

For an existing installation, see [Windows development and WSL packaged startup](./site-docs/docs/LOCAL-STARTUP-WINDOWS-AND-WSL.md)
for the exact start/stop commands, distinct browser URLs, and missing-build troubleshooting.

### Prerequisites

| Tool | Version | Used for |
|---|---:|---|
| JDK | 17, currently patched build preferred | Baobab core and Spring Boot server |
| Node.js + npm | Node 20.19+ or 22.12+ | Angular desk and Vant Flow |
| Python | 3.10+ | Baobab CLI |
| Git | Current | Source checkout |

### 1. Clone Baobab

```bash
mkdir baobab-workspace
cd baobab-workspace
git clone https://github.com/DonnC/baobab-erp.git
cd baobab-erp
```

### 2. Run one local setup command

From the repository root, one command prepares and starts the local stack. Python must be 3.10+ on a fresh checkout; JDK and Node remain prerequisites, not silently installed system-wide.

macOS / Linux:

```bash
python3 baobab.py
```

Windows PowerShell:

```powershell
python baobab.py
```

The default command is `up`. It:

- creates an isolated CLI environment under `baobab-cli/.venv` and installs the editable CLI
- checks JDK, Node/npm and the Maven wrapper; refuses occupied ports owned by untracked processes
- leaves Git checkout/version selection to you (no automatic pull)
- starts with zero custom apps on a fresh workspace; builds only explicitly installed apps
- builds the Spring Boot server with backend tests enabled
- installs client dependencies, including Vant Flow, using `npm ci` and the committed lockfile
- verifies the development desk build, starts the backend and desk, and checks HTTP readiness
- records managed process identities and logs under `.baobab`; a failed launch stops only processes it started

### 3. Open, inspect and stop

macOS / Linux:

```bash
python3 baobab.py status
python3 baobab.py down
```

Windows PowerShell:

```powershell
python baobab.py status
python baobab.py down
```

The explicit `local` profile binds both services to loopback and uses file-backed H2 at `.baobab/local-db/baobab` in PostgreSQL compatibility mode. Existing `baobabDb` files are not migrated or overwritten. `down` preserves databases, apps and uploaded files.

This profile trusts actor headers and enables demo machine credentials and the H2 console. Do not expose it through a proxy, tunnel or public interface. Default server settings disable those development conveniences and core-document authoring; they are **not** a complete production security solution.

Startup always ensures `admin@baobab.local` and the editable example/test account `developer@baobab.local` in the default tenant. Local/test profiles also prepare the compatibility tenant `tenant-alpha`. The admin identity remains active with the protected System Manager role; normal lifecycle/API operations cannot delete, rename, disable or demote it. Existing test-user edits and credentials survive startup. No default human password or production demo machine secret is created. Task is an optional, separately installed custom app; local setup and the production installer never install it automatically. See [seed and authentication policy](./site-docs/docs/AUTHENTICATION.md#seeded-system-and-example-users).

Repeat `up` while both services are healthy to reuse them. After stopping, `up --no-setup` reuses built artifacts. `setup local` prepares without starting and refuses to rebuild tracked running services; `up --skip-tests` is an explicit escape hatch, not the default. Ports 8080/4200 match the desk proxy configuration. Readiness allows five minutes per service and can be adjusted with `up --timeout`. First setup needs network access to Python, Maven and npm registries; later setup still needs dependencies cached or registry access.

Windows local shutdown force-stops the validated process tree; it is not a production graceful-drain mechanism. Use a service manager and a tested shutdown/recovery procedure for real deployments.

An optional workspace-local JDK under `.tools/jdk/<distribution>/bin` is preferred when present; otherwise the CLI resolves system Java. No system-wide Java settings are changed. On Windows, the launcher places JVM selector sockets in `.baobab/ipc`, avoiding problematic redirected temporary directories; the same setting is passed to backend tests.

- Health: <http://localhost:8080/actuator/health>
- API docs: <http://localhost:8080/swagger-ui/index.html>
- H2 console: <http://localhost:8080/h2-console>

Open <http://127.0.0.1:4200>. The Angular development server proxies API and WebSocket traffic to the Spring Boot server. Logs: `.baobab/logs/engine.out.log` and `.baobab/logs/desk.out.log`. See [load-test guidance](./tests/load/README.md) for isolated CLI-driven Locust scenarios and acceptance criteria.

On a fresh local setup, sign in with tenant `default`, username `developer@baobab.local` and password `developer-secret`. This local-only fallback verifies the example account's machine credential; existing account edits are preserved and may change those credentials. Admin has no default login password. Browser tokens stay in memory, so reload requires sign-in. Configure your own identity provider for non-local use.

### Isolated tests and pluggable authentication

```bash
python baobab.py test run
python baobab.py test load --users 5 --spawn-rate 2 --duration 30
python baobab.py test load --database postgres --users 2 --spawn-rate 2 --duration 15
python baobab.py test load --no-build --scenario security --duration 30
python baobab.py test benchmark --levels 5
python baobab.py test report
```

Load tests start a separate server with a new H2 memory database and isolated files/schema; `--database postgres` owns a fresh Docker container instead and verifies authentication across two nodes before load. They never reuse the normal engine or its database. Locust is installed on first use. Every started server run gets `benchmark.md`, including failures, and a shared comparison table under `.baobab/test-runs`. Use `--label` to identify baseline/candidate builds. See [testing safety, benchmark levels and comparison limits](./tests/load/README.md).

`test benchmark` compares lifecycle saves, metadata persistence, known-new append, direct SQL/batching, reads and notification dispatch with a fresh database per cell. The [call-path contract guide](./tests/load/CALL-PATHS.md) explains which guarantees each approach skips; [measured results](./tests/load/RESULTS-2026-10-03.md) include failed/incomplete stress runs. Faster reduced-guarantee SQL is not an equivalent replacement for lifecycle save.

For human login, supply a `BaobabAuthenticationProvider` bean for a custom identity API, configure the built-in HTTP adapter or provide a Spring `AuthenticationManager`/`UserDetailsService`. Providers return a uniform identity with tenant, roles and extensible metadata. No default human password is created. See [authentication configuration](./site-docs/docs/AUTHENTICATION.md).

## Use the CLI

The installed CLI detects a development workspace or compiled runtime from the
current directory. On a deployed server, put its entry point on PATH once, then:

```bash
cd /srv/baobab
baobab start
baobab status
baobab restart
baobab logs
baobab app install /srv/releases/task-release.zip
baobab stop
```

Runtime port and process-owner defaults are saved; `--target` remains available
for automation. Configure a systemd-owned runtime with `baobab runtime configure
--manager systemd --service baobab.service --port 8081` while stopped; the CLI then
uses that unit instead of launching another Java process. See the
[Linux deployment guide](./site-docs/docs/LINUX-TEST-DEPLOYMENT.md) for PATH setup and permissions.

The root launcher already installs the CLI in an isolated environment. The following direct-install commands are optional alternatives.

macOS / Linux:

```bash
python3 -m venv baobab-cli/.venv
baobab-cli/.venv/bin/python -m pip install -e baobab-cli
baobab-cli/.venv/bin/baobab doctor
```

Windows PowerShell:

```powershell
python -m venv baobab-cli\.venv
.\baobab-cli\.venv\Scripts\python.exe -m pip install -e .\baobab-cli
.\baobab-cli\.venv\Scripts\baobab.exe doctor
```

Common workflows:

The examples below use `baobab` for readability. Activate the virtual environment first, or replace `baobab` with the platform-specific executable path shown above.

```bash
baobab setup local

baobab app list
baobab app create
baobab app package baobab-task
baobab app install path/to/app.zip

baobab engine build
baobab engine start
baobab engine status
baobab engine mode builder
baobab engine stop

baobab backup create
baobab backup restore path/to/backup.zip
```

See the [CLI reference](./baobab-cli/README.md) for command details.

## Build an App

```mermaid
flowchart TD
    A["baobab app create"] --> B["App module + manifest"]
    C["Vant Flow builder"] --> D["Authoring JSON"]
    D --> E["Authoring save"]
    E --> F["Backend metadata"]
    E --> G["Generated Java"]
    E --> H["Liquibase changelog"]
    B --> I["Server startup"]
    D --> I
    F --> I
    G --> I
    H --> I
    I --> J["REST + WebSocket + Desk runtime"]
```

An installed app keeps its portable source contract together:

```text
baobab-apps/my-app/
`-- src/main/
    |-- java/com/example/myapp/
    |   |-- document/
    |   |-- hooks/
    |   `-- service/
    `-- resources/
        |-- baobab-app.json
        |-- baobab/metadata/*.bresource.json
        |-- baobab/authoring/*.document.json
        `-- db/changelog/updates/*.xml
```

On startup, Baobab reads `.baobab/installed-apps.json`, loads apps in install order, runs changelogs, prepares the runtime schema, registers hooks, and exposes the desk and API contracts.

The included [`baobab-task`](./baobab-apps/baobab-task) app is the executable reference for links, child tables, hooks, migrations, realtime activity, client scripts, and authored forms.

## Modules

| Module | Responsibility |
|---|---|
| [`baobab-core`](./baobab-core) | Documents, metadata, persistence, relations, naming, hooks, security, and runtime contracts |
| [`baobab-server`](./baobab-server) | Spring Boot host, APIs, bootstrap, authoring persistence, files, and WebSocket wiring |
| [`baobab-client`](./baobab-client) | Angular desk consuming Baobab runtime descriptors and Vant Flow schemas |
| [`baobab-task`](./baobab-apps/baobab-task) | Reference application |
| [`baobab-cli`](./baobab-cli) | Workspace, app, engine, packaging, and backup operations |
| [`baobab-portal-sdk`](./baobab-portal-sdk) | Shared, UI-independent browser transport for custom portals |

## Packaging and Deployment

For a Linux test server, follow the [deployment and external configuration guide](./site-docs/docs/LINUX-TEST-DEPLOYMENT.md), including PostgreSQL, authentication, CLI operations and optional systemd supervision.

Build compiled releases on the development machine (tests run by default):

```bash
python baobab.py release server --output .baobab/packages/server-release.zip
python baobab.py release app task --output .baobab/packages/task-release.zip
python baobab.py release cli --output .baobab/packages/cli
```

Install the CLI wheel on the runtime host, then install only packaged builds:

```powershell
pip install baobab_cli-0.1.5-py3-none-any.whl
baobab release setup server-release.zip --target C:/BaobabRuntime
# Configure .baobab/production.properties: database and real authentication provider.
baobab release start --target C:/BaobabRuntime --port 8081
# Optional NEW app, after core setup (managed H2 example; PostgreSQL requires rehearsal flags).
baobab app install task-release.zip --target C:/BaobabRuntime
baobab release status --target C:/BaobabRuntime --port 8081
```

Use your own runtime target path on Linux/macOS. Java 17 and Python 3.10+ are runtime prerequisites; Git, Maven, Node and Angular tooling stay on the build machine. `app package` creates developer source distributions; `app install` installs sources in a development workspace and compiled releases in a production runtime.

For an IP/port URL under `/baobab`, follow the [fresh WSL/Linux installation guide](./site-docs/docs/FRAMEWORK-ONLY-INSTALLATION.md) and [Nginx prefix guide](./site-docs/docs/NGINX-PREFIX-DEPLOYMENT.md). CLI 0.1.5 retains directory-aware lifecycle commands and adds managed separate-app installation, backup, deactivation, archival removal and recovery.

For a real deployment, configure PostgreSQL, a real authentication provider, TLS/reverse proxy, persistent file storage, backup/restore procedures and process supervision. Container templates are not yet included. See the [production release guide](./site-docs/docs/PRODUCTION-RELEASES.md) and [recorded end-to-end verification](./site-docs/docs/PRODUCTION-RELEASE-VERIFICATION.md); functional verification does not certify production capacity.

## Project Status

Baobab is under active development. Its document runtime, app bootstrap, generic APIs, authoring persistence, hooks, realtime support, CLI, and reference app are working; production deployment templates and broader operational hardening are still in progress.

Use it today to evaluate the architecture, build prototypes, and contribute to the framework. Do not treat it as a finished ERP distribution.

## Documentation

- [Quickstart](./site-docs/01-quickstart.md)
- [Core architecture](./site-docs/02-core-architecture.md)
- [Documents and metadata](./site-docs/03-documents-and-metadata.md)
- [Hooks](./site-docs/05-hooks.md)
- [Desk, Vant Flow, and client APIs](./site-docs/08-desk-vant-client-api.md)
- [Apps, migrations, and runtime workspace](./site-docs/10-apps-migrations-runtime-workspace.md)
- [Security and permissions](./site-docs/14-security-permissions-and-frm-metadata.md)

## Contributing

Issues and pull requests are welcome. Please preserve metadata as the source of truth, keep generated and developer-owned code separate, respect module boundaries, and include tests for changed behavior.

## License

[MIT](./LICENSE) Copyright Donald Chinhuru
