# Baobab

**Build document-centric business applications from metadata with Java, Spring Boot, Angular, and [Vant Flow](https://github.com/DonnC/vant-flow).**

[![Java 17](https://img.shields.io/badge/Java-17-ED8B00?logo=openjdk&logoColor=white)](https://openjdk.org/projects/jdk/17/)
[![Spring Boot 3.3](https://img.shields.io/badge/Spring_Boot-3.3-6DB33F?logo=springboot&logoColor=white)](https://spring.io/projects/spring-boot)
[![Angular 20](https://img.shields.io/badge/Angular-20-DD0031?logo=angular&logoColor=white)](https://angular.dev/)
[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](./LICENSE)

Baobab turns a document definition into the repeated infrastructure an internal system normally needs: storage, generated Java models, generic APIs, lifecycle hooks, migrations, and a runtime Angular desk.

It is a focused, Frappe-inspired framework for Java-first teams—not a full ERP clone.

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

The reference `Project` document shows the full path from schema to working API. Examples are trimmed to keep the contract visible.

<table>
  <thead>
    <tr>
      <th width="18%">Artifact</th>
      <th width="32%">Handled by Baobab</th>
      <th width="50%">Minimal example</th>
    </tr>
  </thead>
  <tbody>
    <tr>
      <td><strong>Vant Flow JSON</strong></td>
      <td>Persisted as the authoring source of truth. Baobab extracts field, storage, relation, and generation metadata from it.</td>
      <td><pre><code>{
  "name": "Project",
  "sections": [{
    "label": "Main",
    "columns": [{
      "fields": [
        {
          "fieldname": "project_name",
          "fieldtype": "Data",
          "mandatory": true,
          "indexed": true
        },
        {
          "fieldname": "status",
          "fieldtype": "Select",
          "options": "Planning\nDone"
        }
      ]
    }]
  }]
}</code></pre></td>
    </tr>
    <tr>
      <td><strong>Generated framework class</strong></td>
      <td>The private/framework-owned side of the generation gap. It can be regenerated safely as the schema changes.</td>
      <td><pre><code>public abstract class _Project
        extends BaobabDocument {
    private String projectName;
    private String status;

    public String getDescription() {
        return readDataValue(
            "description", String.class);
    }
}</code></pre></td>
    </tr>
    <tr>
      <td><strong>Developer class</strong></td>
      <td>The public extension point remains developer-owned and is never overwritten by regeneration.</td>
      <td><pre><code>public class Project extends _Project {
    // Domain behavior stays here.
}</code></pre></td>
    </tr>
    <tr>
      <td><strong>Generic API</strong></td>
      <td>CRUD endpoints are available without writing a document-specific controller.</td>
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

A `ProjectService` class is scaffolded as well, ready for document-specific business methods while the generic CRUD path remains available.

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
| JDK | 17 | Baobab core and Spring Boot server |
| Node.js + npm | Node 20.19+ or 22.12+ | Angular desk and Vant Flow |
| Python | 3.11+ | Baobab CLI |
| Git | Current | Source checkout |

### 1. Clone Baobab and Vant Flow

The client currently links the Baobab integration branch of Vant Flow from a sibling checkout. Keep both repositories in the following layout:

```text
baobab-workspace/
├── baobab-erp/
└── vant-flow/
```

```bash
mkdir baobab-workspace
cd baobab-workspace
git clone https://github.com/DonnC/baobab-erp.git
git clone --branch feat/baobab-vant --single-branch https://github.com/DonnC/vant-flow.git
cd baobab-erp
```

### 2. Build and run the backend

macOS / Linux:

```bash
./mvnw -pl baobab-server -am package -Dmaven.test.skip=true
java -jar baobab-server/target/baobab-server-0.1.0-SNAPSHOT.jar
```

Windows PowerShell:

```powershell
.\mvnw.cmd -pl baobab-server -am package '-Dmaven.test.skip=true'
java -jar .\baobab-server\target\baobab-server-0.1.0-SNAPSHOT.jar
```

The local profile uses file-backed H2 in PostgreSQL compatibility mode.

- Health: <http://localhost:8080/actuator/health>
- API docs: <http://localhost:8080/swagger-ui/index.html>
- H2 console: <http://localhost:8080/h2-console>

### 3. Run the Angular desk

From `baobab-erp`:

```bash
npm --prefix ../vant-flow install
npm --prefix ../vant-flow run lib:build
npm --prefix baobab-client install
npm --prefix baobab-client start
```

Open <http://localhost:4200>. The Angular development server proxies API and WebSocket traffic to the Spring Boot server.

## Use the CLI

Install the CLI in an isolated virtual environment from the repository root.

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
└── src/main/
    ├── java/com/example/myapp/
    │   ├── document/
    │   ├── hooks/
    │   └── service/
    └── resources/
        ├── baobab-app.json
        ├── baobab/metadata/*.bresource.json
        ├── baobab/authoring/*.document.json
        └── db/changelog/updates/*.xml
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

[MIT](./LICENSE) © Donald Chinhuru
