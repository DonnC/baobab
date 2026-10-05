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

Status: active development. The desk now uses API-backed login with configurable authentication providers, rate limiting and optional shared JDBC sessions. Local onboarding provides an example-user fallback, not production credentials. See [authentication](./docs/AUTHENTICATION.md) and [the framework assessment and release gates](./docs/FRAMEWORK-REVIEW.md) before deploying.

Production deployment uses [compiled releases](./docs/PRODUCTION-RELEASES.md): app JARs, built portals and runtime resources, installed by the CLI without a source checkout or frontend build tools. Developer source packages remain a separate workflow.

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

Independent Angular portals can be developed locally and shipped under a chosen URL prefix without using desk forms. New portals use Tailwind v4 and the framework-owned [`@baobab/portal-sdk`](./baobab-portal-sdk/README.md) package, not copied API-client files. The CLI provides `portal create`, `configure`, `install`, `dev`, `test`, `sdk-test`, `build`, `register` and `stage`; portal files are public browser assets, while business APIs retain their authorization. Setup builds installed Angular portals before Java packaging. Deployed portals are served by Baobab's main Spring server; the Angular dev server is optional hot-reload tooling, not another production service. See [portals and production adoption boundaries](./docs/PORTALS.md).

The Task app ships **Task Operations**, an independent Angular + Tailwind delivery workspace hosted by Baobab at `http://127.0.0.1:8080/task-portal/`: all-tenant delivery totals, server-filtered/paginated work, project context, and real task creation/updates through the document lifecycle. Run `python baobab.py up`, then optionally `python baobab.py portal seed-demo task operations`. See the [example portal guide](./baobab-apps/baobab-task/portals/operations/README.md) for login, development, testing, packaging and limitations.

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

## How It Works

```mermaid
flowchart LR
    A["Vant Flow builder"] --> B["DocumentDefinition JSON"]
    B --> C["Baobab authoring save"]
    C --> D["Persist authoring schema"]
    C --> E["Extract backend metadata"]
    E --> F["Generate Java + Liquibase"]
    D --> G["Angular runtime form"]
    E --> H["BaobabDB + generic APIs"]
    F --> H
    H --> G
    I["Optional AI / MCP tools"] --> B
```

The complete Vant Flow schema remains the UI source of truth. Baobab extracts only the smaller contract needed by the backend.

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

### Prerequisites

| Tool | Version | Used for |
|---|---:|---|
| JDK | 17, currently patched build preferred | Baobab core and Spring Boot server |
| Node.js + npm | Node 20.19+ or 22.12+ | Angular desk and Vant Flow |
| Python | 3.11+ | Baobab CLI |
| Git | Current | Source checkout |

### 1. Clone Baobab

```bash
mkdir baobab-workspace
cd baobab-workspace
git clone https://github.com/DonnC/baobab-erp.git
cd baobab-erp
```

### 2. Run one local setup command

From the repository root, one command prepares and starts the local stack. Python must be 3.11+ on a fresh checkout; JDK and Node remain prerequisites, not silently installed system-wide.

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
- ensures the reference `baobab-task` app is installed in `.baobab/installed-apps.json`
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

Startup always ensures `admin@baobab.local` and the editable example/test account `developer@baobab.local` in the default tenant. Local/test profiles also prepare the compatibility tenant `tenant-alpha`. The admin identity remains active with the protected System Manager role; normal lifecycle/API operations cannot delete, rename, disable or demote it. Existing test-user edits and credentials survive startup. No default human password or production demo machine secret is created. The Task app is an onboarding example installed by local setup, not a mandatory business module. See [seed and authentication policy](./docs/AUTHENTICATION.md#seeded-system-and-example-users).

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

For human login, supply a `BaobabAuthenticationProvider` bean for a custom identity API, configure the built-in HTTP adapter or provide a Spring `AuthenticationManager`/`UserDetailsService`. Providers return a uniform identity with tenant, roles and extensible metadata. No default human password is created. See [authentication configuration](./docs/AUTHENTICATION.md).

## Use the CLI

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

## Packaging and Deployment

Package an app for another Baobab workspace:

```bash
baobab app package baobab-task
baobab app install path/to/baobab-task-0.1.0.zip --build
```

Build the server JAR:

macOS / Linux:

```bash
./mvnw -pl baobab-server -am package -Dmaven.test.skip=true
```

Windows PowerShell:

```powershell
.\mvnw.cmd -pl baobab-server -am package '-Dmaven.test.skip=true'
```

Run the JAR against a Baobab workspace:

```bash
java -Dbaobab.bootstrap.workspaceRoot=/srv/baobab-workspace \
  -jar baobab-server/target/baobab-server-0.1.0-SNAPSHOT.jar
```

For a production deployment, provide environment-specific Spring configuration and PostgreSQL credentials, persist the workspace and file storage, and run the JAR under your normal process supervisor. Container templates are not yet included.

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
