# Changelog

User-visible changes are recorded here. Entries under `Unreleased` are not a published release. Dated build entries describe verified packages, not a promise of production readiness. Framework, CLI and custom-app versions are independent.

## Unreleased

### Added

- Record scopes. `BaobabRecordScope` beans limit which records of a document a user reaches, such as one branch or their own clients. Conditions are added to list queries and link pickers, records outside the scope answer 404, and saves that would move a record out are refused. Filters gain an `IN` operator.
- Password management for local accounts: `POST /api/auth/password` for users changing their own, and `PUT /api/auth/users/{email}/password` for anyone allowed to edit users. `BaobabCredentialManager` lets an app provide its own. Previously a local account's password could only be set by the installer.
- `BaobabTokenAuthenticator` accepts bearer tokens issued by other systems, such as an identity server or a partner, and maps them to a Baobab identity.
- A sign-in provider can ask for another step, such as a one-time code, by throwing `BaobabSignInChallenge`; clients answer with `factors` on the next login request.
- Field policies. An app registers `BaobabFieldPolicy` beans to hide or mask fields in every record the document API and link pickers return, and to protect fields the current user may not set. Form scripts could only hide values on screen; a policy keeps them on the server.
- App-to-app dependencies. `baobab-app.json` entries accept version constraints (`"customer >=0.2.0,<1.0.0"`), and `app create --depends-on <app>` declares them. Install, enable, uninstall, delete, deactivate and upgrade now check the resulting set of enabled apps before changing anything. Builds include dependency app modules. App releases leave out dependency app JARs. The server refuses to start when an enabled app's dependency is missing or disabled. `app list` shows dependencies.
- The `baobab` command. The first `python baobab.py` run installs a small launcher (`~/.local/bin` on Linux and WSL, the user WindowsApps folder on Windows). It runs the CLI of the clone containing the current folder, or hands over to the packaged runtime CLI on servers. `python baobab.py` keeps working. Set `BAOBAB_NO_COMMAND=1` to opt out.
- `baobab dev` starts the local stack and watches core, server and installed apps. Each Java or metadata change rebuilds only the affected modules with tests skipped and restarts the backend; an app-only change does not repackage the server, and a failed build is reported without stopping the watch.
- PostgreSQL `app install` no longer needs a hand-made rehearsal database. When the runtime's database role may create databases, the CLI creates `baobab_rehearsal_<app>_<id>`, rehearses there and drops it after success (keeping it after a failure). `--rehearsal-db-url` and `--rehearsal-db-user` remain for roles without `CREATEDB`.
- `baobab app install <git-url> [--branch <name>]` clones an app repository into `baobab-apps/`, registers it and builds it.
- `app create` initializes the new app as its own git repository with a `.gitignore`.
- Edit conflicts are detectable. Every update increments a document's `version`; a `PUT` that sends the `version` it loaded receives `409 Conflict` (`ERR-RES-007`) instead of overwriting a newer save. Requests without `version` behave as before.
- Framework metrics (document, database, hook and audit timings, hook failures) are published to Spring Boot Actuator and any Micrometer registry, such as Prometheus. Previously they were collected but never exposed.
- Asynchronous hook and background job failures are recorded in `ExceptionLog` (sources `hook` and `job`), as are framework errors that return a 5xx status.
- Async executor sizes are configurable with `baobab.async.core-pool-size`, `max-pool-size` and `queue-capacity`.
- A Background work page covers asynchronous hooks and background jobs, with configuration and limits.
- Scheduled jobs. `@BaobabJob(schedule = "@daily")` runs a method on a cron schedule. Each one is a Scheduled Job record in Desk with its next and last run and last status. Administrators can pause it or change its schedule, and the change survives restarts. Every run is queued as a background job, so its outcome and errors show in Desk.
- Default scheduled jobs: exception log cleanup (daily) and background job cleanup (completed after 7 days, failed after 30; `baobab.jobs.completed-retention-days`, `baobab.jobs.failed-retention-days`).
- System Metric records in Desk: each server publishes its metrics every minute (count, average and max ms per metric and tag set).
- Several servers can share a database and all run the job worker and scheduler: queued jobs and scheduled runs are claimed with a conditional update, so each runs once. The worker now runs up to 10 jobs per poll, oldest first.
- Jobs left `Running` by a stopped server are marked `Failed` with an "Interrupted" error at startup.
- Desk stays signed in across reloads and new tabs. Sign-in sets an `HttpOnly`, `SameSite=Strict` session cookie that page scripts cannot read; changing data with it requires the tenant header and a request from the same site. API clients keep using the Bearer token.
- Sessions slide: activity keeps them alive, 15 idle minutes end them, and `baobab.security.sessions.max-lifetime-seconds` (default 12 hours) caps them. Previously every session ended 15 minutes after sign-in, however active the user was.

### Fixed

- Servers sharing a database apply permission changes within `baobab.security.permission-sync-seconds` (default 2). Each server cleared only its own permission cache, so a disabled user or removed grant kept working on the others for up to 30 seconds.
- Raw SQL is read-only in practice, not only by its first word. `SELECT * FROM OLD TABLE (DELETE ...)` on H2 and a data-changing `WITH` on PostgreSQL passed the `SELECT`/`WITH` check and changed data. Queries are now refused when they contain a second statement or anything that changes data, and each one runs in a transaction (or savepoint) that is rolled back, read-only on PostgreSQL.
- Disabling a user ends their open sessions on the next request, and permission or role changes apply to open sessions at once. Sessions previously kept the roles and status they had at sign-in until they expired.
- Design rights are scoped to the documents they name. A user who could design any one document could also read every document's records, including users and error logs, and design every other document.
- User records no longer return the machine-client secret hash, and change history records that a secret changed without its value.
- `RolePermission` is defined once. A second copy without change tracking could replace it depending on classpath order, so permission edits went unaudited on some machines. Two bundled definitions with the same name now stop startup.
- A role can no longer hold two permission rules for the same document or module, which Desk created when two boxes were ticked quickly; a document rule always records its module. `write` and `delete` also grant `read`.
- Machine-client IDs are unique, and a client ID is looked up directly instead of scanning up to 500 users.
- Check fields default to a real boolean. Their `"0"` or `"1"` default reached the runtime definition as text, so creating a `RolePermission` through the API without every flag failed with 400.
- The request context no longer carries placeholder values (a fixed user id, branch, manager and organization); `Baobab.user()` exposes the user's email, name, tenant and roles.
- A document authored in Desk can be used immediately: saving it grants the Developer role the same document permissions it receives at startup, without overriding administrator edits. Previously, creating its first record failed with 403 until the server restarted.
- `baobab setup` passes on a fresh clone. The server no longer fails to start when `.baobab/installed-apps.json` does not exist yet (no apps are installed). Server tests use their own fixture workspace with the Task example installed, instead of the developer's app state, and the build compiles the Task example before them. `app delete` refuses the Task example because the server tests need it; uninstall it instead.
- Deleting a document also deletes its child-table rows. They were previously left behind.
- `Baobab.sql(...)` works; it always failed with a NullPointerException.
- Naming series place the sequence where the pattern puts it: `INV-{####}-{YYYY}` gives `INV-0001-2026`, not `INV--20260001`. A blank field used in a name is reported as a validation error, not a server error.
- On PostgreSQL, two saves that start a new naming prefix at the same moment no longer fail one of them.
- A failed background job records the job's own exception. Previously it recorded only the reflection wrapper without its cause.
- `ExceptionLog` retention works. It could not filter on `created_at`, so every run failed quietly and nothing was purged; it also covered only the default tenant and at most 500 entries. It now purges expired entries of every tenant in batches until none remain.
- List filters accept the standard columns `name`, `owner`, `created_by`, `modified_by`, `created_at`, `modified_at` and `docstatus`, in the API and in `BaobabDB`.
- A burst of asynchronous work no longer fails a request whose save already committed; the work runs on the calling thread when the pool is full.
- Background job arguments and error logs are saved. They were text fields kept in Java fields while the schema stores text in `additional_data`, so both were silently dropped. The same applied to `ExceptionLog.exception_class` and to a client script's `script` and `metadata` when set through the typed class.
- Job methods that take no arguments run when the job carries arguments, such as scheduled runs.

### Changed

- The Desk role permissions screen lists roles beside a grid of every document, grouped by module, with icon toggles for read, edit, create, delete and design. Column and module headers grant or remove a permission for every document shown, a module can be designable as a whole, and a filter shows only what a role can use. Each click saves at once without a notice; clicks on the same rule are sent one after another, so fast clicking never creates duplicates. Users who cannot change permission rules see the grid read-only.
- The Desk sidebar groups core pages under Access, Build and Operations, each collapsible and remembered per browser. Sign-out moved into the account menu behind the avatar. List toolbars use icon buttons with tooltips, and the home page greets by time of day.
- Desk loads the form engine and code editor only when a record or form opens, which cuts the JavaScript downloaded before sign-in from about 1.47 MB to 0.53 MB.
- Resolved permissions are cached per user for `baobab.security.permission-cache-seconds` (default 30) and cleared when a `User`, `Role` or `RolePermission` changes. Authenticated requests no longer reload the user, roles and permission rules each time, and machine clients no longer check their BCrypt secret on every call (about 100 ms each); last use is recorded at most every ten minutes.
- Desk uses the released Vant Flow `^1.1.0` instead of the moving `baobab` npm tag, and takes its Baobab integration from the `vant-flow/baobab` entry point. Opening a linked record now respects the path Desk is served from.
- **Breaking:** document metadata, APIs and classes use one "document type" vocabulary. Existing databases and workspaces are not migrated; start from a fresh database and update custom app definitions and scripts to the new names.
  - Fields that name another document's type: `reference_type` on Comment, WorkflowAction and ExceptionLog, `ref_type` on Version and `attached_to_type` on File. Generated accessors follow (`getReferenceType`, `getAttachedToType`).
  - Document definitions mark child documents with `is_child_table`, the same flag Vant Flow uses. `/api/system/status` lists documents under `loaded_document_types`.
  - Form metadata is served only under `/api/core/document`; the older alias path is removed.
  - Server authoring classes are named `BaobabDocumentAuthoring*`.
- CLI 0.2.0 has one command per task. A clone uses `up`, `down` and `setup`; a packaged runtime uses `start`, `stop` and `restart`; `status`, `logs`, `app` and `backup` work in both. In a clone, `start`, `stop` and `restart` now refuse and point to `up` and `down` instead of running the development stack. `setup local` is now `setup`, and `release status` is now `status --check`. Runtime snapshots use `backup create` and `backup restore`. The Linux installer and release check script use the new commands. Update scripts and runbooks when you install CLI 0.2.0.
- The framework clone ignores `baobab-apps/` except the Task example, so app repositories inside it are never committed into Baobab.
- Install state now lives only in `.baobab/installed-apps.json`. Installing or uninstalling an app no longer rewrites the app's own `baobab-app.json`. The `/apps` API reports registered apps as installed and enabled.
- `app delete` refuses to remove an app folder with uncommitted or unpushed git work.
- `app create` records the author from `git config user.name`.
- The Task example describes itself as the reference app, and its README shows a readable client script.
- Framework verification also runs on pull requests.
- The README and docs home explain the problem Baobab solves and what it provides, and a new Concepts page defines the terms used throughout the docs.
- `main` is the development branch: clone instructions no longer need `--branch feat/v1`, and source links point to `main`.
- Documentation lives only in `docs/`. New pages cover relations, external systems and virtual documents, and upgrade policy and contracts. Authentication and access now documents providers, sessions, machine clients and the role and permission model; lifecycle, scripts, document API, realtime, portals, configuration and architecture gained hooks, client-script and `frm.metadata` reference, REST and file examples, document methods, ExceptionLog, tenants and core documents. Capabilities and limitations lists known gaps.
- Release bundles ship the current operator pages and the changelog with a generated README; `build_bundle.py` no longer takes `--notes`.
- Staging a portal build replaces the previous build instead of accumulating old hashed assets in the app's source and releases.
- Shortened the README to one local setup path, with prerequisites, login details and stop/restart commands.
- Added issue and pull-request templates, community conduct guidance and this changelog.
- Removed superseded manual Linux deployment and October 9 revision-specific installation guides; current setup uses the framework-only runbook. Historical test evidence remains available.
- Reorganized documentation around quickstart, app development and operations; removed deployment incident walkthroughs and duplicate local-startup guides.
- The H2 console is off unless the `local` profile is active. The packaged runtime and installer already disabled it; a server JAR started any other way had it enabled.
- Background jobs run only methods marked `@BaobabJob`. A queued job names its bean and method as data and runs as the system, so any other method is refused.
- The document API ignores server-owned fields in request bodies: `tenant_id`, `owner`, `created_by`, `created_at`, `modified_by`, `modified_at` and `version`, plus `id` and `name` on `PUT`. A `PUT` could previously redirect the update to another record by sending its `id`.
- List requests return at most 1000 rows; larger `limit` values are capped.
- Shared text helpers (`BaobabTextUtils`) replace copies of the same checks in core services.
- `baobab.exceptions.cleanup-interval-ms` is replaced by the cleanup's schedule, editable on its Scheduled Job record. `baobab.exceptions.retention-days` is unchanged.
- Removed `BaobabVantSchemaInterpreter`, an unused second form-to-metadata mapper that rejected Url, Html, JSONTable and ChildTable fields. The persistence docs now list which field types get their own column.
- More shared helpers replace copies: `TenantContext.runAs`/`callAs`/`system` for running as another tenant or as the system, `VantSchemaFields` for reading form schemas, `BaobabDocument.fieldValue`, and shared time, UUID and JSON-column conversion.

### Removed

| Removed command | Use instead |
| --- | --- |
| `engine build`, `engine start`, `engine stop`, `engine restart`, `engine status` | `setup`, `up`, `down`, `status` |
| `engine mode` (it edited the tracked `application.yml`) | Packaged runtimes always run in live mode |
| `local-status` | `status` |
| `future` | — |
| `setup local` | `setup` |
| `release install` | `app install`, which checks dependencies, backs up and rehearses first |
| `release start`, `release stop` | `start`, `stop` |
| `release status` | `status --check` |
| `app package` | Share apps through git; build releases with `release app` |
| `app backup`, `app restore` | `backup create`, `backup restore` |

- Editor tooling files under `baobab-client/.agents`.
- The installer's `--retire-failed-20261009` and `--resume-20261009` options and their script, which handled one superseded October 2026 installer build.
- `site-docs/`: its guidance moved into `docs/`, and dated verification records are summarized in this changelog.
- Unused screenshots; the README image moved to `docs/assets/`.
- Superseded Task portal builds; only the build referenced by the portal's `index.html` remains.
- The `TaskerRuntime` experiment: its Task metadata, its generated classes in `baobab-server` and 14 server changelog files. Spring Liquibase is disabled for the server, so those files never ran; where Task was installed, the empty `tabTaskerRuntime` table it created stays unused.

### CLI 0.1.7

- Fixed PostgreSQL 14 integrity probes by sending transaction control and SELECT as separate `psql -c` requests on one connection. Empty or malformed results now produce a redacted, actionable error.
- Rehearsal and recovery copies clear live systemd sudo authorization when switching to CLI process ownership.
- Invalid app directories are rejected before stopping the live runtime. Downloaded ZIPs belong under `.baobab/releases`; installed apps remain under `baobab-apps`.
- Documented the operator-confirmed Ubuntu 22.04 core installation, existing Nginx port 7000 prefix deployment and successful separate Task installation on 21 October 2026.
- Verified integrity probes and dump/restore on matching PostgreSQL 14–18 clients/servers, plus 15 packaged Task lifecycle checks each on PostgreSQL 14 and 16.

## Installer build 2026-10-20

Includes CLI 0.1.6; reuses the compiled framework/Desk and separate Task package from 2026-10-18. Fresh-install evaluation bundle, not a database upgrade.

### Fixed

- Replaced installer Polkit JavaScript rules with three exact service-control sudo permissions, validated before startup. This removes the Ubuntu 22.04 legacy-Polkit authorization dependency.
- Service operations fail without interactive authentication and never fall back to another process owner. Failed installation archives its newly created sudo policy along with the runtime.
- Recognized Java's graceful shutdown exit status 143 in the systemd unit rather than marking a clean stop as failed.
- Removed the obsolete in-place 20261009 resume script and outdated duplicate installation steps; retained guarded retirement for the recognized never-booted failure.

See [Install on Linux](docs/operate/install.mdx) and [Updates and recovery](docs/operate/updates.mdx).

## Build 2026-10-18

Source: [`6eb3713`](https://github.com/DonnC/baobab/commit/6eb3713a77af40ede89ff023f0b8adfeda190b86). Includes CLI 0.1.5. Evaluation build; not a stable framework release.

### Added

- Separate compiled app installation after the framework is running, with backup, deactivation, archival removal, reactivation and restore to a new target.
- H2 candidate checks and guarded PostgreSQL installation rehearsals that compare existing records and database constraints before accepting an app.
- Core-only Linux and WSL installation instructions and a separately packaged Task example.

### Changed

- Fresh source and compiled installations start with no custom apps. Task must be explicitly installed.
- App builds use a temporary Maven reactor; the framework build no longer depends on Task.
- Local installed-app state is no longer version-controlled. Existing source users must preserve their registry before updating; see [Manage apps](docs/operate/apps.mdx).

### Fixed

- Installer database settings now configure the Baobab datasource as well as Spring's datasource.
- Runtime launch works from outside the service directory.
- Naming counters may advance during migration checks but cannot reset or move backwards.

### Verification and upgrade limits

Verification covered 15 lifecycle checks each on isolated H2 and PostgreSQL, CLI regression tests and WSL installer checks. No new capacity benchmark was performed for this build.

This is a fresh-install package, not an overwrite upgrade. PostgreSQL updates require the documented artifact-bound backup and rehearsal procedure. Existing-version H2 replacement and destructive or data-transforming upgrades remain blocked. Follow [updates and recovery](docs/operate/updates.mdx).

## Earlier development

Before this changelog, work was recorded in Git and dated engineering notes. Major milestones include [compiled release packaging](https://github.com/DonnC/baobab/commit/1af9fa2), [authentication and benchmark tooling](https://github.com/DonnC/baobab/commit/30b3bea), and [PostgreSQL upgrade guards](https://github.com/DonnC/baobab/commit/a373a58). These are development milestones, not retroactively numbered releases.
