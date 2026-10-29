# Baobab

A document-driven framework for internal business applications, built with Spring Boot, Angular and a Python CLI.

Define documents, add business rules and choose your interface. Baobab provides schema generation, REST APIs, lifecycle hooks, permissions and Desk, its Angular workspace. Apps can also ship custom Angular portals on the same server.

![A Project document in Baobab Desk](docs/assets/document-view.png)

## Get started

Requires Git, Java JDK 17, Python 3.10+ with pip and venv, and Node.js 22.12+ (22.x).

```sh
git clone --branch feat/v1 https://github.com/DonnC/baobab.git
cd baobab
python baobab.py up
```

The first run also installs the `baobab` command, so afterwards you run `baobab up`, `baobab down` and so on from anywhere inside the clone. It installs dependencies, runs backend tests, builds the framework and starts Desk. Local development uses H2; no database server or Docker is required.

Open [Desk](http://127.0.0.1:4200/login):

| Workspace | Email | Password |
| --- | --- | --- |
| `default` | `developer@baobab.local` | `developer-secret` |

Development credentials are local-only. Server installations use passwords set during setup.

```sh
baobab down              # Stop without deleting data
baobab up --no-setup     # Restart the existing build
```

Core starts without custom apps. [Install the Task example](docs/start/quickstart.mdx#install-the-task-example) to explore documents and an app-owned portal.

## Build your application

An app owns its documents, services, business rules and optional portals. Baobab supplies the shared infrastructure:

```mermaid
flowchart LR
    Definitions[Document definitions] --> Generation[Java models and Liquibase migrations]
    Generation --> Services[Document services and hooks]
    Services --> Database[(Database)]
    API[REST API] --> Services
    Desk[Angular Desk] --> API
    Portals[Custom portals and integrations] --> API
    CLI[Python CLI] --> Deployment[Build and app management]
```

Use document services for lifecycle writes, custom endpoints for business commands, and lower-level persistence where you need explicit control. Apps run as trusted code in a shared JVM.

Baobab is a framework, not an ERP suite. It is under active development; see [capabilities and limitations](docs/reference/status.mdx).

## Documentation

- [Quickstart](docs/start/quickstart.mdx) — run Baobab and explore Task.
- [Build an app](docs/build.mdx) — documents, services, scripts and portals.
- [Architecture](docs/start/architecture.mdx) — generation, request handling and persistence.
- [Deploy on Linux](docs/operate/install.mdx) — compiled packages, configuration and Nginx.
- [Updates and recovery](docs/operate/updates.mdx) — framework, apps, portals and CLI.
- [Changelog](CHANGELOG.md) · [Releases](https://github.com/DonnC/baobab/releases)

## Contributing

See [Contributing](CONTRIBUTING.md), [Code of conduct](CODE_OF_CONDUCT.md) and [Security](SECURITY.md).

[MIT license](LICENSE) · Created by Donald Chinhuru.
