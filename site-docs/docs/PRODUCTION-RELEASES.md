# Compiled production releases

> Current fresh deployments: use [framework-only WSL/Linux installation](FRAMEWORK-ONLY-INSTALLATION.md), then [separate custom app management](CUSTOM-APP-MANAGEMENT.md). The release-format details below remain useful; older direct-install examples do not replace the current rehearsal and update safeguards.

Existing installations on CLI 0.1.4 must use [guarded upgrades and matched recovery](DATA-SAFE-UPGRADES.md).
Setup/install examples below are **fresh-install only**. Existing release replacement
requires an exact supported contract, PostgreSQL restore rehearsal and data-preservation checks.

Development and deployment are different workflows. Keep Java, Angular, Tailwind,
SDK imports, lockfiles and build configuration in Git on the development machine.
Production installs compiled packages only. It does not compile an app, run npm,
or require the developer's source tree.

See [Linux server deployment](./FRAMEWORK-ONLY-INSTALLATION.md) for transfer, installation,
external YAML/property configuration, environment secrets, restart behavior and
systemd examples. Do not modify configuration embedded in verified release JARs.

For the complete procedure **starting with receiving the ZIP**, use
[installation and updates](INSTALLER-AND-UPDATES.md). It is the primary Linux
operator runbook: fresh setup, Nginx, matched backups/recovery, separate framework,
custom-app and portal updates, and major/sequential upgrade paths. The commands
below describe packaging and alternative manual deployment, not a substitute for
that runbook's migration and compatibility checks.

## Build on the development machine

Use the CLI, with Java/Maven and the frontend toolchain available:

```powershell
python baobab.py test run
python baobab.py release server --output .baobab/packages/server-release.zip
python baobab.py release app task --output .baobab/packages/task-release.zip
python baobab.py release cli --output .baobab/packages/cli
```

Builds run backend regression tests by default. App release builds compile the
registered portals before compiling Java, and collect runtime dependencies.
`--no-build` explicitly packages existing artifacts; use it only after a verified
build, not as the normal release workflow. Output filenames must be new: an
existing release is never silently overwritten.

The framework server release contains its executable JAR and the compiled Angular
Desk. Desk is mounted at `/desk-ui/` (login: `/desk-ui/login`, workspace:
`/desk-ui/desk`), leaving public page and app portal routes independent. App
developers cannot claim this framework-reserved prefix. No port-4200 development
server is part of a production deployment.

The app release contains its compiled JAR, compiled frontend, runtime manifests,
document metadata, authoring descriptors and migrations. These JSON/XML resources
are runtime contracts, not Java/Angular development sources. Extra app runtime
dependency JARs are included in `lib/`; dependencies supplied by the framework
server are excluded. The JAR also embeds the app resources. External resource
copies let the existing metadata, migration and portal loaders work without
requiring a source layout. This intentionally is not a universal JAR-only loader.

The ZIP wrapper provides a file inventory and SHA-256 checksums. Checksums detect
corruption, not publisher authenticity: install only trusted releases. Installed
app Java code runs in the server process and is not sandboxed. The older
`app package` command remains a **developer source distribution**, and production
installation rejects it.

## Install on a production host

Install a patched Java 17 JDK and Python 3.10+, then the CLI wheel and its Python dependencies.
Neither Node, Angular, Maven nor a Git checkout is required for runtime operations.
Use an empty target directory, separate from any source workspace:

```powershell
pip install baobab_cli-0.1.2-py3-none-any.whl
baobab release setup server-release.zip --target C:/BaobabRuntime
baobab release start --target C:/BaobabRuntime --port 8081
baobab release install task-release.zip --target C:/BaobabRuntime --port 8081
baobab release status --target C:/BaobabRuntime --port 8081
```

`install` validates the package, stops the CLI-owned runtime if running, installs
the app, preserves its install order, and restarts the server. Spring app
components, metadata, migrations and portal routes are rediscovered on restart.
This is restart-based deployment, not live Java hot replacement or zero downtime.
Use `--no-restart` only when the runtime is already stopped. Server upgrades also
require a stop before `release setup` replaces the framework JAR.

Once installed, the directory-aware CLI provides `baobab start`, `stop`, `restart`,
`status`, `logs`, `app list` and `app install` from the runtime directory. Configure
the saved port/process owner with `runtime configure`; systemd-owned installations
delegate to their verified unit. Advanced `release` commands remain available and
honor the same settings. See the Linux guide for one-time PATH setup.

Previous app/server artifacts are retained under `.baobab/releases`. App installation
does not replace the database, uploaded files, runtime configuration or backups.
Before a schema-changing release, take and verify a database backup: restoring an
old JAR **does not undo a migration**. Automatic database rollback is not claimed.
The previous app directory is restored if staging/state update fails; startup
failure requires inspection and an explicit recovery decision.

## Configuration and security

Edit `.baobab/production.properties` before operating the runtime. Configure the
database and a real authentication provider (a custom app provider, Spring user
store, `baobab.security.authentication.api-url`, or explicitly initialized built-in
local credentials as described in the installer/authentication guide). Two framework identities are
always seeded on a fresh database at server startup in both test and production:
`admin@baobab.local` (protected superadmin) and `developer@baobab.local` (editable
example/test user). `seed-demo-users=false` disables demo credentials, not those
identity records. Production does not seed known demo credentials or provide a
default admin password. Without a configured authentication store/provider, browser login cannot
succeed; this is deliberate, not a hidden fallback account.

Runtime launch forces live mode, disables core authoring, development actor-header
authentication, demo credentials and the H2 console. It binds to loopback for a
reverse proxy; configure TLS, host routing and exposure at that boundary. The
default database is local H2 for evaluation; select PostgreSQL and configure
backup/restore and shared authentication storage for serious deployments. This
release tooling does not certify capacity, HA, TLS or disaster recovery.

## Verify the deployed build, without touching production data

On the developer/test host with the Task browser test runner installed:

```powershell
python baobab.py release verify --target C:/BaobabRuntime
```

Verification launches the **deployed server and app JARs**, reads the **deployed
portal build**, and exercises login, reads, document edits, child preservation,
task creation, logout and mobile layout. When the runtime includes Desk, it also
signs in through the compiled Desk and opens the portal-created Task by deep link.
Its process uses a generated H2 memory
database, isolated schema/file/log locations and test-only credentials. It never
seeds the operational database. The test process is stopped afterward; the
normal production runtime is not stopped by verification.

Results and screenshots are retained under the selected runtime's
`.baobab/test-runs/<run-id>/`. The manifest records `compiled_only`, runtime root,
server checksum, status and cleanup. This is a functional release check, not a
500/1,000/10,000-user benchmark; existing Locust benchmark workflows remain separate.

The browser runner and its development dependencies are intentionally not shipped
to production. The installable CLI's setup/install/start/stop commands do not need
the source workspace; release build and Task verification commands do.
