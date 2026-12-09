# Baobab

A framework for building business applications with Spring Boot and Angular, and running many of them on one platform.

**[Documentation](https://docs.page/DonnC/baobab)** · [Quickstart](https://docs.page/DonnC/baobab/start/quickstart) · [Changelog](CHANGELOG.md)

> **Developer preview.** Baobab is under active development and not yet recommended for production. See [capabilities and limitations](docs/reference/status.mdx) and the [security status](SECURITY.md).

Teams that build internal tools often end up with a separate service, database, portal and deployment for every small feature. Each one repeats the same work: sign-in, permissions, data models, migrations, CRUD screens, integration clients, packaging and server setup. Baobab does that shared work once. Developers build **apps**: the documents, business rules and screens that are specific to their problem. Baobab runs them together and handles the rest.

![A Project record in Baobab Desk, with its change history open](docs/assets/document-view.png)

## What you get

- **Documents from metadata.** Describe a document and its fields; Baobab generates Java models and database migrations and serves a REST API for it.
- **Business rules where they belong.** Services and lifecycle hooks run on every save, whether it comes from a form, a portal or an API client.
- **Desk.** An Angular workspace for every document, with no frontend code to write: lists that filter, sort and count on the server, forms laid out in a drag-and-drop builder, client scripts, comments and field-by-field change history.
- **Roles that travel with the app.** Apps ship their roles and permissions; administrators tick the actions each role may perform, and record scopes and field policies limit what each user sees, in Desk and the API alike.
- **Portals.** When an app needs its own experience, ship a custom Angular (or any SPA) frontend inside the app, served by the same server and using the same APIs.
- **Shared services.** Pluggable sign-in, files, background and scheduled jobs, realtime notifications and error logs for every app.
- **Apps that arrive ready to explore.** An app can ship sample records, form scripts, pages and roles; ask for the samples at install time and every screen has something to show.
- **Apps that build on each other.** Put a shared integration, such as a customer lookup or a messaging gateway, in one app; other apps declare a dependency and call it.
- **An assistant in Desk (experimental).** Ask how to build or run something, or about your records. It knows Baobab from the same guides developers read, acts as the signed-in user, and asks before it reads or changes data.
- **One command line.** `baobab` sets up a clone, runs it locally, creates and installs apps, builds releases, and installs, backs up and upgrades servers with rehearsal and recovery.

![Filtering the Task list by status and priority](docs/assets/screens/desk-list-filter.png)

### Assistant (experimental)

Open the assistant from the top bar for general questions, or beside **Activity** on any record to ask about that record. It suggests values you apply to the form and save as usual; searches, changes and read-only SQL each wait for your approval and are recorded in the audit log. It works with Anthropic (Claude) and any OpenAI-compatible server, including local models. Administrators turn it on in **AI Settings**. See [Assistant](docs/build/assistant.mdx).

![The assistant beside a Project record, suggesting an end date that has been applied to the form](docs/assets/screens/desk-assistant-record.png)

## Get started

You need Git, Java 17, Python 3.10 or newer and Node.js 22.12 or newer. No database server or Docker: local runs use an embedded database.

**1. Clone and start**

```sh
git clone https://github.com/DonnC/baobab.git
cd baobab
python3 baobab.py up
```

The first run installs the `baobab` command, builds everything and starts Baobab. It takes a few minutes. On Windows, use `python` instead of `python3`.

**2. Pick the examples**

The first run asks, once, whether to install each example app; the answer defaults to no. Say yes to **task** for the full tour.

| Example | What it is |
| --- | --- |
| `task` | Projects, tasks and timesheets, with sample records, a form script, a web page and a portal |
| `java-rpa-playwright` | A Java browser bot that runs inside Baobab |

**3. Sign in to Desk**

Open [http://127.0.0.1:4200](http://127.0.0.1:4200/login) and sign in to workspace `default` as `developer@baobab.local` with password `developer-secret`. These local accounts exist only on your machine.

**4. Look around**

- **Task** in the sidebar: three projects and eighteen tasks with sub-tasks, comments, timesheets and change history, all sample data you can edit.
- Open a project: its form script shows **Tasks at a glance**, with progress and what is blocked or overdue.
- Under **Pages** on the Task module: the **Task summary** web page, and the **Operations** portal, a separate Angular app served at [http://127.0.0.1:8080/task-portal/](http://127.0.0.1:8080/task-portal/) with the same sign-in.
- **Documents**, **Client Scripts** and **Web Pages** under Build: change a form in the drag-and-drop builder, or add a document of your own.

**5. Stop and start again**

```sh
baobab down              # stops everything and keeps your data
baobab up --no-setup     # starts again without rebuilding
```

Missed the examples? `baobab setup --example task`. Next, read the [quickstart](https://docs.page/DonnC/baobab/start/quickstart) and [build your first app](https://docs.page/DonnC/baobab/build).

## Build your application

An app is its own git repository inside `baobab-apps/`. It owns its documents, services, business rules and optional portals; Baobab supplies the shared infrastructure:

```mermaid
flowchart LR
    Definitions[Document definitions] --> Generation[Java models and Liquibase migrations]
    Generation --> Services[Document services and hooks]
    Services --> Database[(Database)]
    API[REST API] --> Services
    Desk[Angular Desk] --> API
    Portals[Custom portals and integrations] --> API
    CLI[baobab CLI] --> Deployment[Build, install and upgrade]
```

```sh
baobab app create                                           # Scaffold a new app
baobab app install https://github.com/team/baobab-expenses.git   # Add a teammate's app
baobab release app expenses --output expenses-release.zip   # Package it for a server
```

On a server, `baobab app install expenses-release.zip` takes a backup, rehearses the installation on a copy and only then installs it.

Apps run as trusted code in a shared JVM. Baobab is under active development; see [capabilities and limitations](docs/reference/status.mdx) before planning a deployment.

## Documentation

- [Quickstart](docs/start/quickstart.mdx): run Baobab and explore Task.
- [Concepts](docs/start/concepts.mdx): the terms used throughout the docs.
- [Build an app](docs/build.mdx): documents, services, scripts and portals.
- [Architecture](docs/start/architecture.mdx): generation, request handling and persistence.
- [Deploy on Linux](docs/operate/install.mdx): compiled packages, configuration and Nginx.
- [Updates and recovery](docs/operate/updates.mdx): framework, apps, portals and CLI.
- [Agent skills](.agents/skills/README.md): teach a coding agent how to build with Baobab.
- [Changelog](CHANGELOG.md)

## Contributing

See [Contributing](CONTRIBUTING.md), [Code of conduct](CODE_OF_CONDUCT.md) and [Security](SECURITY.md).

[MIT license](LICENSE) · Created by Donald Chinhuru.
