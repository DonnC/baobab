# Baobab

A document-driven framework for internal business applications, built with Java, Spring Boot, Angular and a Python CLI.

Define your documents, then add your business logic. Baobab provides database schema generation, document APIs, lifecycle hooks, permissions and an Angular workspace called Desk. Custom apps can also ship their own Angular portals.

Baobab is a framework, not a finished ERP. It takes inspiration from document-driven systems without trying to reproduce them. It is under active development; start with local evaluation and review the [current limitations](docs/reference/status.mdx) before using real business data.

Core and the optional Task app have been deployed successfully on an Ubuntu 22.04 server with PostgreSQL, systemd and Nginx. See the [installation guide](docs/operate/install.mdx) for the verified setup and its limits.

## Try it locally

Install [Git](https://git-scm.com/downloads), [Java JDK 17](https://adoptium.net/temurin/releases/?version=17), [Python 3.10 or newer](https://www.python.org/downloads/) and [Node.js 22.12 or newer in the 22.x series](https://nodejs.org/en/download). npm comes with Node.js. Python needs pip and virtual-environment support.

Open a terminal (PowerShell on Windows, Terminal on macOS or Linux), then run:

```sh
git clone --branch feat/v1 https://github.com/DonnC/baobab.git
cd baobab
python baobab.py up
```

On macOS or Linux, use `python3` instead of `python` if that is your Python command. The current framework lives on `feat/v1`; `main` does not yet contain this setup.

The first run downloads dependencies, runs backend tests, builds and starts the server and Desk. Wait for the readiness message. No database installation, Docker or separate Maven installation is needed: local setup uses H2 and the included Maven wrapper.

Open [Baobab Desk](http://127.0.0.1:4200/login) and sign in:

| Field | Value |
| --- | --- |
| Workspace | `default` |
| Email | `developer@baobab.local` |
| Password | `developer-secret` |

These credentials apply to a fresh source-development setup only. Keep it on your computer; do not expose this development profile to a network. Packaged installations use the passwords chosen during installation.

Baobab starts with **no custom apps**. To explore the optional Task app and its portal, follow [install the example app](docs/start/quickstart.mdx#optionally-install-task-as-a-custom-app).

```sh
python baobab.py status             # Check the services
python baobab.py down               # Stop; keep your data
python baobab.py up --no-setup       # Start again without rebuilding
```

If setup fails, see [startup and troubleshooting](docs/start/local-testing.mdx). After changing source, stop the services and run `python baobab.py setup local` before starting again.

![A Project document in Baobab Desk, from the optional Task app](screenshots/document-view.png)

## How it fits together

```mermaid
flowchart LR
    A[App document definitions] --> B[Java models and database migrations]
    B --> C[Spring Boot document services]
    C --> D[REST APIs and lifecycle hooks]
    D --> E[Angular Desk]
    D --> F[Custom portals and external clients]
    G[Python CLI] --> B
    G --> H[Build, install, back up and operate]
```

Your app owns its business rules and screens. The framework supplies reusable document infrastructure. Apps run in the same JVM and are trusted code, not sandboxed plugins. See [architecture](docs/start/architecture.mdx) for generation, security and runtime boundaries.

## Documentation and releases

- [Documentation](docs/index.mdx): setup, app development and operations.
- [Linux installation](docs/operate/install.mdx) and [optional WSL testing](docs/start/wsl.mdx): use compiled packages rather than building on the server.
- [Custom apps](docs/operate/apps.mdx): installation, backup, updates and removal.
- [Changelog](CHANGELOG.md) and [release downloads](https://github.com/DonnC/baobab/releases).

## Contribute

Bug reports, documentation improvements and pull requests are welcome. Read [contributing](CONTRIBUTING.md), the [code of conduct](CODE_OF_CONDUCT.md) and [security policy](SECURITY.md). Report vulnerabilities privately, not in public issues.

Licensed under [MIT](LICENSE). Created by Donald Chinhuru.
