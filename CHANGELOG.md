# Changelog

User-visible changes are recorded here. Entries under `Unreleased` are not a published release. Framework, CLI and custom-app versions are independent.

## Unreleased: developer preview

The first public version: framework `0.1.0-SNAPSHOT`, CLI `0.2.0`. Baobab is under active development; read [capabilities and limitations](docs/reference/status.mdx) before planning a deployment.

### Building apps

- Independent automation SDKs now live under `sdk/java/rpa` and `sdk/python/rpa`; the portal transport lives under `sdk/typescript/portal`. Java contracts and management clients have no Spring or Baobab runtime dependency. Typed automation failures retain explicit effect certainty, and workflow implementation IDs derive from one configured version.
- Reference sources are separated into the native `baobab-apps/baobab-java-rpa-playwright` app and standalone `examples/python-rpa-selenium` project. Python runs without a manager by default; optional managed execution uses operator-approved, tenant-scoped workflow registration rather than a Java wrapper. Java examples are discovered by the root Maven profile without being implicitly installed. The native example includes a disabled-by-default durable interval schedule.
- New `rpa create/register/start/status/control` CLI commands scaffold independent Java/Python projects and manage authenticated runs. Native apps can inject the shared `AutomationManager`; guarded run-data changes require a safe boundary and exact revision. Optional opaque account references allow different accounts to execute independently while the same account remains exclusive. Standalone Python snapshots and account quarantine prevent blind replay after process loss; local locks are not cross-host coordination.
- Source-app builds now collect their runtime dependencies for installed-app loading, matching the existing compiled-release library mechanism instead of requiring server-side handwiring.

- Automation operations overview with tenant-wide counters, authenticated worker presence, explicit Java/Python/external kinds, run filters and a collapsible whole-row inspector. Python SDK helpers reuse document/File/async ExceptionLog APIs with scoped run evidence. Browser Demo now ships as optional reference source; its worker runs independently of Desk, with explicit host-process controls. First interactive clone setup offers reference apps; unattended setup selects them only with `--example`.
- New File uploads attribute ownership to the canonical authenticated user ID, not a display name; existing ownership is left unchanged. This preserves strict ownership checks for bot evidence and scoped file access.
- Installed-app configuration is discovered before Spring parses conditional beans and `@Bean` methods; automation scaffolds declare their required compile dependency. Desk automation exposes step resources, escaped operator outputs and checkpoints for live session/recovery demonstrations.
- Experimental automation orchestration, disabled by default: bounded automatic dispatch/recovery, durable sequential routing, Java/external workers, sequenced checkpoints, shared resources, pause/stop and reconciliation, expiring events/deadlines, bounded retries, independent delivery intents and interval schedules. `app create --rpa java` creates native app wiring; independent bots use `rpa create`. Artifact/version guards and permission-gated Desk management remain in place. All 39 scenario IDs have H2/PostgreSQL-mode lifecycle checks; the mock is not real PostgreSQL certification. Site documentation refresh is deferred until code acceptance.
- Documents from metadata. Describe a document and its fields; Baobab generates Java models and Liquibase migrations and serves a REST API for it. Child tables, links between documents, naming series and change history for tracked documents are included.
- Services and lifecycle hooks run on every save, from Desk, a portal or an API client. Hooks can run synchronously or asynchronously; failures are recorded in `ExceptionLog`.
- Edit conflicts are detected: a `PUT` that sends the `version` it loaded receives `409 Conflict` instead of overwriting a newer save.
- Background jobs (`@BaobabJob`) and scheduled jobs (`@BaobabJob(schedule = "@daily")`), each visible in Desk with its last run, status and errors. Several servers can share a database and run the worker and scheduler; each job runs once.
- Apps are their own git repositories in `baobab-apps/`, can depend on each other with version constraints, and can ship their own Angular (or any SPA) portal served by the framework.
- Data access for app code: the document API applies hooks, validation and history; read-only raw SQL is available for reports and joins, tenant-scoped by default. See [persistence](docs/build/persistence.mdx) for when to use which.
- Framework metrics are published through Spring Boot Actuator and Micrometer.

### Desk

- An Angular workspace with list views, forms, a form builder, client scripts and change history, with no frontend code to write.
- Client scripts and Web Pages call server methods with `baobab.call_method`.
- A role permissions grid: roles beside every document, grouped by module, with icon toggles, bulk grants per column or module, and saves that never create duplicate rules.
- Sign-in uses an `HttpOnly`, `SameSite=Strict` session cookie, so reloads and new tabs stay signed in. Sessions slide with activity, end after 15 idle minutes and last at most 12 hours.
- The form engine and code editor load only when a record or form opens.

### Security and access

- Private files are readable only by people who may read the record they are attached to, or by their uploader while unattached, and uploading needs create or edit rights on the document type. Any signed-in user could previously fetch any private file of their tenant by id.
- Realtime is authorized: anonymous and cross-site sockets are refused, connections subscribe only to their own user and tenant, clients cannot publish, and document events reach only users who may read that document type. Desk receives notifications again for users signed in with the session cookie.
- Roles and permissions per module and document: read, create, write, delete and design. Changes apply to open sessions on their next request, and to every server sharing the database within `baobab.security.permission-sync-seconds` (default 2).
- Extension points an app implements as Spring beans:
  - `BaobabAuthenticationProvider` to sign in against any identity store, with `BaobabSignInChallenge` for a second step such as a one-time code.
  - `BaobabTokenAuthenticator` to accept bearer tokens issued by another system.
  - `BaobabCredentialManager` to set and change passwords; local accounts provide one, with endpoints for users and administrators.
  - `BaobabRecordScope` to limit which records a user reaches, such as one branch.
  - `BaobabFieldPolicy` to hide, mask or protect fields on the server.
- Machine clients with hashed secrets for integrations.
- Safe defaults: the H2 console, development actor headers and demo credentials are off unless the `local` profile is active.

### Agent skills

- Skills in `.agents/skills/` teach a coding agent how to build with Baobab, covering apps, documents, business logic, data access, security, forms, portals, background work, integrations, operations, the CLI and testing. The documentation site serves them, and every docs page, to agents over MCP at `https://docs.page/DonnC/baobab/mcp`. See [agent skills](docs/reference/agent-skills.mdx).

### Command line and operations

- Several separate sites on one server. `sudo baobab site add NAME --port PORT` adds a site with its own OS account, service, runtime, CLI, database and port, refusing a name, port or database another site uses, and `baobab site list` shows every site and whether it is answering.
- Starting a server with many apps stays fast. Baobab records each schema and app changelog it applied and skips unchanged ones, so an unchanged boot no longer pays for every document: schema sync for 300 documents went from 77 s to under 0.1 s in a measured run. `baobab.schema.skip-unchanged=false` runs everything on each start.
- Every app shares one classloader, so `release app` and `app install` refuse an app whose bundled libraries clash with the framework's or another app's versions; `app install` does so before the server is stopped, and upgrades before anything is changed.
- Portal files whose names carry a build hash are cached by browsers for a year; `index.html` is re-checked on every visit.
- Desk filters the module list once there are more than eight modules.
- One `baobab` command: `up`, `down`, `dev`, `setup` and `test` in a clone; `start`, `stop` and `restart` on a packaged server; `status`, `logs`, `app` and `backup` in both.
- `baobab dev` rebuilds and restarts only what changed.
- `baobab app install` takes a backup and rehearses the installation on a copy of the database before installing, on H2 and PostgreSQL.
- `baobab app update` replaces an installed app with a newer release in one command on PostgreSQL. New migrations and portal builds travel in the app's ZIP, and the update is rehearsed the same way.
- One file deploys Baobab to a Linux server. `baobab release bundle` writes `dist/baobab-install.sh`, the installer with the whole release inside; `sudo bash baobab-install.sh` checks every file and installs. The release is kept on the server, so afterwards everything is a `baobab` command: `sudo baobab site add` for a further site and `sudo baobab release import` for a newer release, which also updates every site's CLI. Versions are recorded inside the file. Updates are guarded, with backup and recovery. See [Install on Linux](docs/operate/install.mdx) and [Updates and recovery](docs/operate/updates.mdx).
- `sudo bash baobab-install.sh --replace` starts a server over in one command: it lists every Baobab installation on the server, asks you to type `replace`, then removes them with their data, empties the chosen PostgreSQL database and installs fresh. `--check` shows the list without changing anything.
