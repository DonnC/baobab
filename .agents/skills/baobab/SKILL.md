---
name: baobab
description: Start here for any work on the Baobab framework or an app built on it. Explains what Baobab is, its vocabulary, how a clone differs from a server, the rules that apply everywhere, and which Baobab skill covers each task. Use whenever a project contains baobab-app.json, baobab-apps/, baobab-cli/bin/baobab or a baobab command, or the user mentions Baobab, Desk, a document, a portal or a bresource file.
---

# Baobab

Baobab is a framework for business applications on Spring Boot 4.2 / Java 25 with Angular. It does the shared work once: sign-in, permissions, data models, migrations, screens, files, realtime, jobs and server operations. Developers build **apps** that hold only their own documents, rules and screens.

Baobab is plumbing. It gives interfaces and enforcement points; it holds no domain policy. Approval rules, ownership, currency, warehousing and the like belong in apps, and an app can become another app's dependency.

## Which skill to use

| Task | Skill |
| --- | --- |
| Create an app, structure it, depend on another app, add a library, build a release ZIP | `baobab-apps` |
| Define or change a document, fields, naming, links, child tables, migrations | `baobab-documents` |
| Business rules, services, hooks, `@BaobabMethod`, commands | `baobab-business-logic` |
| Approval workflows, committees, returns, My approvals | `baobab-workflows` |
| Printing records, Print Layouts, PDFs from app code | `baobab-documents` (Printing) |
| REST API, files, `Baobab.*`, `BaobabDB`, raw SQL, filtering, performance of reads | `baobab-data-access` |
| Sign-in, identity providers, tokens, roles, record scopes, field policies, tenants | `baobab-security` |
| Desk forms, form layout, client scripts, `frm`, custom buttons | `baobab-forms` |
| Custom frontends, `@baobab/web`, Web Pages, guest pages | `baobab-portals` |
| Async hooks, background and scheduled jobs, realtime, metrics, error logs | `baobab-background-work` |
| Calling other systems, external clients, virtual documents, assistant tools, knowledge and model providers | `baobab-integrations` |
| Deploy, sites, Nginx, configuration, install or update apps on a server, backup, recovery | `baobab-operations` |
| Exact commands and flags | `baobab-cli` |
| Tests, load tests, reading logs, diagnosing failures | `baobab-testing` |

## Vocabulary

| Term | Meaning |
| --- | --- |
| Clone | A checkout of the Baobab repository, where the framework and apps are developed. Uses `baobab up` and `baobab down`. |
| Server | A running Baobab with PostgreSQL, from the Docker image built in a clone, with the apps inside. |
| App | A unit of functionality: documents, services, hooks, portals. Its own git repository inside `baobab-apps/`. Trusted Java code, not a sandboxed plugin. |
| Document | A business record type (`Task`) and its records, defined by metadata. Say document or document type. |
| Metadata | `<Document>.bresource.json`: identity, fields, storage, naming, relations. |
| Authoring | `<Document>.document.json`: the form layout. |
| Service | The Java class that owns a document's rules. Every lifecycle save runs through it. |
| Hook | Code run at a lifecycle stage, synchronously or asynchronously after commit. |
| Desk | The ready-made Angular workspace: lists, forms, form builder, history. |
| Client script | JavaScript on a Desk form. Shapes the experience; never enforces a rule. |
| Portal | A custom frontend shipped in an app and served by the same server. |
| Web Page | A page stored as a document, lighter than a portal. |
| Virtual document | A document whose records live elsewhere, reached through a persistence adapter. |
| Tenant | A set of data, users and permissions inside one installation. Row-level. |
| Site | A complete separate installation on a server: own account, service, database and port. |
| Release | A compiled ZIP of the server or an app. |
| Guarded upgrade | Replacing an installed release after a backup, a rehearsal on a copy and a data comparison. |

## Repository map

| Path | Owns |
| --- | --- |
| `baobab-core/` | Document contracts, metadata, services, hooks, persistence, generation, jobs |
| `baobab-server/` | Spring hosting, request security, REST APIs, bootstrap, portal hosting |
| `desk/` | Desk (Angular 22) |
| `extensions/` | Optional framework modules kept out of the core runtime's dependencies, such as `baobab-ai` (assistant model providers) |
| `sdk/typescript/web/` | `@baobab/web`: the browser API client, design tokens, `bb-` CSS classes and Tailwind theme |
| `desk/projects/ui-angular/` | `@baobab/ui-angular`, the Angular components Desk and portals share |
| `sdk/java/rpa/`, `sdk/python/rpa/` | Independent automation SDKs |
| `baobab-cli/` | The Python `baobab` command |
| `baobab-apps/` | Custom apps use separate repositories. Task and Java Playwright are optional reference apps |
| `baobab-apps/python-rpa-selenium/` | Standalone Python bot, not an installed Java app |
| `baobab-apps/baobab-task/` | The reference app: read it for working examples of everything |
| `docs/` | The documentation site |
| `scripts/` | Installer scripts (`install/`), smoke and upgrade checks (`smoke/`) and automation proofs (`automation/`) |
| `sdk/` | Portal and RPA client libraries |

Business rules never go in `baobab-core`, `baobab-server` or `desk`. If a change is specific to one domain, it goes in an app.

## Clone or server

A clone has `baobab-cli/bin/baobab` and `baobab-core/`; a server runs the Docker image (`docker compose`).

| | Clone | Server (Docker) |
| --- | --- | --- |
| Start and stop | `baobab up`, `baobab down` | `scripts/docker/up.sh`, `docker compose stop` |
| Database | H2 in `.baobab/local-db/` | PostgreSQL |
| Desk URL | `http://127.0.0.1:8080/desk-ui/login` (`:4200/login` with `up --desk-dev`) | `/desk-ui/login`, behind your proxy |
| Mode | `builder`: document authoring allowed | `live`: authoring refused |
| An app is | Source in `baobab-apps/` | Built into the image |

Fresh clone sign-in: workspace `default`, `developer@baobab.local` / `developer-secret`. Machine client: `developer-client` / `developer-secret`. These exist only in fresh local clones. The Docker image generates passwords at first start.

## Reuse first: what already exists

Before writing anything new, find the existing feature and use or extend it. A new mechanism needs a stated reason why the existing one cannot serve. Check this list first:

| Need | Already there |
| --- | --- |
| A choice from known values | Select (`value \| Label` lines); MultiSelect for several, stored as a list |
| JSON, scripts, queries | Code field, with the language in `options` |
| A formatted message | Text Editor; plain Text for SMS-style text |
| A hint in an empty field | The field's `placeholder`, never a description paragraph |
| Show, require or lock a field on a condition | `depends_on`, `mandatory_depends_on`, `read_only_depends_on` |
| Form behaviour that depends on data | A client script (`frm.on`, `frm.set_df_property`, `frm.set_filter`), shipped from `src/main/resources/baobab/client-scripts/<Document>.js`; core ones are editable only in contributor mode |
| Records a feature needs out of the box | Shipped records, updated while unedited, like shipped client scripts |
| Server rules, actions | Document service hooks, `@BaobabMethod` |
| Slow or scheduled work | `JobManager` background jobs |
| Sending a message | `Baobab.notify(event)`, `NotificationEvent` beans, `BaobabNotificationChannel` providers |
| JSON | `BaobabJsonUtils` |
| Who may do what | Role permissions, record scopes, field policies |

Do not build form logic in Desk Angular when a form property or a client script can hold it.

## Rules that apply everywhere

1. **Server rules are authoritative.** Hiding a field or disabling a button in a script enforces nothing. Validation, ownership, state transitions and confidentiality go in Java.
2. **Writes go through the lifecycle.** Use the REST API or a document service. Raw SQL is read-only by design.
3. **Code is trusted; check permissions yourself.** REST requests are checked before your code runs, but services never check permissions. Use `Baobab.requirePermission` when acting on request input.
4. **Never edit generated files.** `_Document.java` is regenerated. Put code in `Document.java` and `DocumentService.java`.
5. **Never edit a migration that has run.** Add a new one. Migrations for a released app must be additive.
6. **Hooks are not delivery guarantees.** Async hooks and realtime are in memory and lost on restart. Durable work is a background job or an outbox the app builds.
7. **Never change a server by hand.** Do not copy loose app or portal files into a container. Build a new image.
8. **Never put a machine-client secret or token in browser code**, and never put secrets in `metadata` fields returned to browsers.
9. **Stop before rebuilding.** Run `baobab down` first on Windows, where a running server locks its JAR.
10. **Do not erase `.baobab/local-db/` or `.baobab/files/`** to work around a startup problem.

## Known gaps

State these honestly rather than promising them:

- List API filters and sort cover a document's own fields only, one sort field at a time; no paths into child tables or linked documents.
- Async hooks are not durable and there is no built-in outbox.
- Saving a document definition updates files, schema and registry in separate steps; a failure before the table changes puts the previous definition back, and a later one is finished by saving again.
- The document cache is local to each server; another server can show a record up to five minutes old.
- No built-in one-time codes (extension point only) and no email verification for self-registered customers. Single sign-on, Desk password screens and a forgotten-password email for local accounts ship.
- Field policies do not cover `Version` history, list filters on the protected field, or raw SQL.
- Realtime uses an in-process broker, so it does not span servers.
- Built on Spring Boot 4.2, Spring Framework 7.1 and Jackson 3 (`tools.jackson`). The server and apps use Java 25; external bots on the RPA SDK can use 17 or newer.
- No demonstrated capacity figure. Size with workload-specific tests.
- Baobab is a developer preview, under active development.

Check `docs/reference/status.mdx` for the current list.
