<p align="center">
  <img src="docs/assets/baobab-logo.png" alt="Baobab" width="96">
</p>

<h1 align="center">Baobab</h1>

<p align="center">
  Build business apps on Spring Boot and Angular, and run them together on one platform.
</p>

<p align="center">
  <a href="https://github.com/DonnC/baobab/actions/workflows/verify.yml"><img src="https://github.com/DonnC/baobab/actions/workflows/verify.yml/badge.svg?branch=develop" alt="Build"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-MIT-blue.svg" alt="MIT license"></a>
  <img src="https://img.shields.io/badge/status-developer%20preview-orange.svg" alt="Developer preview">
  <img src="https://img.shields.io/badge/Java-25-red.svg" alt="Java 25">
  <img src="https://img.shields.io/badge/Angular-22-dd0031.svg" alt="Angular 22">
</p>

<p align="center">
  <a href="https://docs.page/DonnC/baobab"><b>Documentation</b></a> ·
  <a href="https://docs.page/DonnC/baobab/start/quickstart">Quickstart</a> ·
  <a href="https://docs.page/DonnC/baobab/build">Build an app</a> ·
  <a href="CHANGELOG.md">Changelog</a>
</p>

![A Project record in Baobab Desk, with its change history open](docs/assets/document-view.png)

## Why Baobab

Every internal tool needs sign-in, permissions, data models, migrations, screens and deployment. Baobab provides them once. You write **apps**: the documents, rules and screens specific to your business.

## Features

<table>
  <tr>
    <td width="50%" valign="top">
      <img src="docs/assets/screens/desk-builder.png" alt="The form builder">
      <h3>Documents from metadata</h3>
      Describe a document and its fields. Baobab generates the Java model, the database migration and a REST API, and Desk lays out the form in a drag-and-drop builder.
    </td>
    <td width="50%" valign="top">
      <img src="docs/assets/screens/desk-list-filter.png" alt="Filtering the Task list">
      <h3>Desk, with no frontend code</h3>
      Lists that filter, sort and count on the server, forms, comments, client scripts and field-by-field change history for every document.
    </td>
  </tr>
  <tr>
    <td width="50%" valign="top">
      <img src="docs/assets/screens/desk-role-permission.png" alt="Role permissions">
      <h3>Roles that ship with the app</h3>
      Apps bring their roles. Administrators tick what each role may do, and record scopes and field policies apply in Desk and the API alike.
    </td>
    <td width="50%" valign="top">
      <img src="docs/assets/task-portal-overview.png" alt="A custom portal">
      <h3>Custom portals</h3>
      When an app needs its own experience, ship an Angular (or any SPA) portal inside it, served by the same server on the same APIs.
    </td>
  </tr>
  <tr>
    <td width="50%" valign="top">
      <img src="docs/assets/screens/desk-background-jobs.png" alt="Background jobs">
      <h3>Shared services</h3>
      Sign-in providers, notifications and announcements, files, background and scheduled jobs, realtime updates, audit and error logs, ready for every app.
    </td>
    <td width="50%" valign="top">
      <img src="docs/assets/screens/desk-assistant-record.png" alt="The assistant beside a record">
      <h3>Assistant <sup>experimental</sup></h3>
      Ask about Baobab or your records. It acts as the signed-in user, asks before it reads or changes data, and works with Claude or any OpenAI-compatible model. <a href="docs/build/assistant.mdx">Read more</a>.
    </td>
  </tr>
  <tr>
    <td width="50%" valign="top">
      <img src="docs/assets/screens/desk-workflow-builder.png" alt="The visual workflow builder">
      <h3>Approval workflows</h3>
      Route a document through review: one approver, 2 of 5 or a whole role, returns for corrections, conditions on amounts, deadlines with reminders and escalation. Build them in a form or a visual builder. <a href="docs/build/workflows.mdx">Read more</a>.
    </td>
    <td width="50%" valign="top">
      <img src="docs/assets/screens/desk-print-builder.png" alt="The print layout builder">
      <h3>Printing and reports</h3>
      Print any record to PDF from layouts built by drag and drop, with letterheads and QR codes. Reports group, total and filter on the server, and export to CSV, Excel or PDF. <a href="docs/build/printing.mdx">Printing</a> · <a href="docs/build/reports.mdx">Reports</a>.
    </td>
  </tr>
</table>

Also included: apps that depend on each other, sample data on install, data import, trees such as an organisation chart, single sign-on for your other apps, and one `baobab` command for development, releases, backups and upgrades.

## Quick start

You need Git, Java 25 and Node.js 22.22.3+, 24.15+ or 26+. No database server or Docker.

```sh
git clone https://github.com/DonnC/baobab.git
cd baobab
baobab-cli/bin/baobab up
```

Open [127.0.0.1:8080/desk-ui/login](http://127.0.0.1:8080/desk-ui/login) and sign in to workspace `default` as `developer@baobab.local` / `developer-secret` (local only).

Link `baobab-cli/bin/baobab` into your PATH as `baobab`. The example app installs like any app: `baobab app install baobab-apps/baobab-task`, then `baobab up`.

```sh
baobab down              # stop, keeping your data
baobab up --watch        # rebuild and restart on every change
baobab logs task -f      # follow one app's log
```

Next: the [quickstart](https://docs.page/DonnC/baobab/start/quickstart) tour.

### Or with Docker

To run Baobab on a server, or try it with PostgreSQL and nothing but Docker installed, build the image and start it with one script:

```sh
git clone https://github.com/DonnC/baobab.git
cd baobab
scripts/docker/up.sh
```

It prints the address and the sign-in passwords. [Run with Docker](docs/operate/docker.mdx) covers apps, settings, updates and backups.

## How it works

An app is its own git repository inside `baobab-apps/`. It owns its documents, services and portals; Baobab runs it alongside other apps.

```mermaid
flowchart LR
    Definitions[Document definitions] --> Generation[Java models and migrations]
    Generation --> Services[Services and hooks]
    Services --> Database[(Database)]
    API[REST API] --> Services
    Desk[Desk] --> API
    Portals[Portals and integrations] --> API
```

```sh
baobab app create Expenses                            # scaffold an app
baobab up                                            # build it and start
scripts/docker/up.sh --apps "expenses"               # a server image with it inside
```

## Documentation

| | |
| --- | --- |
| [Quickstart](docs/start/quickstart.mdx) | Run Baobab and explore the Task example |
| [Concepts](docs/start/concepts.mdx) | The terms used throughout the docs |
| [Build an app](docs/build.mdx) | Documents, services, scripts and portals |
| [Architecture](docs/start/architecture.mdx) | Generation, requests and persistence |
| [Run with Docker](docs/operate/docker.mdx) | Build the image and start it with PostgreSQL |
| [Command line](docs/reference/cli.mdx) | Every `baobab` command |
| [Agent skills](.agents/skills/README.md) | Teach a coding agent to build with Baobab |

## Status

Baobab is a developer preview and not yet recommended for production. Apps run as trusted code in one JVM. See [capabilities and limitations](docs/reference/status.mdx) and [security](SECURITY.md).

## Contributing

Issues and pull requests are welcome. Start with [Contributing](CONTRIBUTING.md) and the [Code of conduct](CODE_OF_CONDUCT.md).

## License

[MIT](LICENSE) © Donald Chinhuru and Baobab contributors.
