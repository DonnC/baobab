# baobab-cli

`baobab-cli` is the Python operator CLI for Baobab development workspaces and compiled production runtimes. It owns terminal-friendly workflows such as workspace inspection, app creation, compiled releases, installation, local engine control, and backup/restore.

The richer day-to-day authoring experience can live in the Baobab desk UI, but the CLI keeps repeatable operations scriptable.

## Why Python

The CLI is intentionally Python-first:

- predictable local scripting
- fast iteration
- easy packaging inside a virtual environment
- cross-platform filesystem and subprocess support
- typed commands with `Typer` and readable terminal output with `Rich`

## Current Commands

### Guarded production upgrades (0.1.4)

`release setup` and `release install` are fresh-install commands, not overwrite
shortcuts. Existing PostgreSQL releases use `release upgrade identity`, `prepare`,
`rehearse`, `apply`, `accept` and `restore`. See the complete
[data-safety and recovery runbook](../site-docs/docs/DATA-SAFE-UPGRADES.md) for required
contracts, paused writers, separate empty databases, passwords, unsupported changes
and major/sequential update rules. `test upgrade --baseline OLD.zip --candidate NEW.zip
--app-package APP.zip` reproduces the real PostgreSQL regression with an owned Docker
container, never your normal database. It is not a throughput benchmark.

### Everyday runtime commands

With the wheel installed and `baobab` on PATH, change into the deployed runtime:

```bash
cd /srv/baobab
baobab start
baobab status
baobab restart
baobab logs --lines 50
baobab app list
baobab app install /srv/releases/task-release.zip
baobab stop
```

No source checkout or activation is needed when using the installed entry point.
The nearest parent workspace/runtime is detected; `--target` is available for
scripts. A successful `start --port 8082` remembers that port. Use
`runtime configure --port 8081` while stopped to set defaults. Operator settings
live in `.baobab/operator.json`; business configuration remains external Spring
properties/YAML. Unknown directories fail instead of selecting the CLI's own
installation directory.

For a configured systemd unit, use
`baobab runtime configure --manager systemd --service baobab.service --port 8081`.
Commands then control that unit and use journal logs, never launch a second JVM.
Unit/runtime ownership is verified; denied service permissions fail without a
Java fallback. Delegate systemd permissions explicitly. Development workspaces
use the local backend/Desk stack instead. Source-only operations remain source-only.
Low-level `release` commands remain available and also respect saved runtime
ownership and port settings. See [Linux installation and PATH setup](../site-docs/docs/FRAMEWORK-ONLY-INSTALLATION.md#linux-server-installation).

### Development and advanced operations

Recommended repository entry point: `python baobab.py` (or `python3 baobab.py`) from the repository root. It bootstraps the workspace-local CLI and defaults to `up`. Use `python baobab.py --help` to discover all command families.

```bash
baobab up
baobab up --no-setup
baobab down
baobab status
baobab doctor
baobab setup local
baobab app list
baobab app create
baobab app install path/to/app-or-package.zip
baobab app package baobab-task
baobab app uninstall baobab-task
baobab app delete baobab-task
baobab engine build
baobab engine start
baobab engine stop
baobab engine restart
baobab engine status
baobab engine mode builder
baobab engine mode live
baobab backup create
baobab backup restore path/to/backup.zip
```

### Compiled production deployment

Build on a development host, keeping Java/Angular sources and lockfiles in Git:

```powershell
python baobab.py release server --output server-release.zip
python baobab.py release app task --output task-release.zip
python baobab.py release cli --output cli-wheel
```

Install the CLI wheel on the runtime host, then use compiled packages only:

```powershell
baobab release setup server-release.zip --target C:/BaobabRuntime
# Configure production.properties and local/custom authentication before first start.
baobab release start --target C:/BaobabRuntime
# Optional separate app, managed H2 example:
baobab app install task-release.zip --target C:/BaobabRuntime
baobab release status --target C:/BaobabRuntime
```

`app install` stops the owned runtime, snapshots and rehearses a new compiled app
before activation, without Maven, Node, Angular or a Git checkout. PostgreSQL
additionally requires paused writers and a separate empty rehearsal database.
Configure a real
authentication provider and database in `.baobab/production.properties`; demo
credentials are disabled. `app package` remains a developer source archive, not
a production release. See [framework-only installation](../site-docs/docs/FRAMEWORK-ONLY-INSTALLATION.md)
and [app management](../site-docs/docs/CUSTOM-APP-MANAGEMENT.md).

### CLI tests

`test run` builds/tests the Java reactor and runs CLI regressions. `test load` installs Locust as needed, builds/tests the backend by default, then starts its own disposable H2 server. `--database postgres` instead owns a fresh Docker container and verifies shared sessions/revocation and login throttling across two server processes before Locust. It never uses a normal engine/database or accepts an external host. PostgreSQL mode requires Docker; H2 remains the lightweight default.

```bash
python baobab.py test run
python baobab.py test load --users 5 --spawn-rate 2 --duration 30
python baobab.py test load --database postgres --users 2 --spawn-rate 2 --duration 15
python baobab.py test load --no-build --scenario mixed --users 10 --duration 60
python baobab.py test benchmark --levels 5
python baobab.py test benchmark --no-build --paths service-update,sql-update --levels 500 --duration 60
python baobab.py test report
```

Scenarios: `read`, `mixed`, `security`. `--label baseline` or `--label after-cache-change` identifies a measured build; it does not change execution paths. Each started server run writes a benchmark Markdown report and cleanup manifest under `.baobab/test-runs/<run-id>`, including failed runs. `test report` regenerates these and `.baobab/test-runs/comparison.md`. See [load testing and the 500 to 10,000 user protocol](../tests/load/README.md).

Previewed future command families are exposed through:

```bash
baobab future
```

## Project Layout

```text
baobab-cli/
  src/baobab_cli/
    commands/
    services/
    cli.py
    main.py
```

## Virtual Environment Setup

Windows PowerShell:

```powershell
cd baobab-cli
python -m venv .venv
.\.venv\Scripts\Activate.ps1
python -m pip install --upgrade pip
python -m pip install -e .
baobab --help
```

If you have not installed the package into the virtualenv yet, you can still run the source-tree launcher:

```powershell
cd baobab-cli
.\.venv\Scripts\python.exe .\baobab.py --help
```

macOS / Linux:

```bash
cd baobab-cli
python3 -m venv .venv
source .venv/bin/activate
python -m pip install --upgrade pip
python -m pip install -e .
baobab --help
```

Without the editable install, use:

```bash
cd baobab-cli
.venv/bin/python ./baobab.py --help
```

## Command Design

The CLI is split into three tiers:

- safe local inspection commands
- local orchestration commands that mutate the workspace or manage the engine
- future privileged/admin commands for deeper maintenance

See [docs/COMMAND-DESIGN.md](./site-docs/docs/COMMAND-DESIGN.md) for the detailed research notes and roadmap.

## Current Command Notes

### `baobab setup local`

Bootstraps the current workspace for local development using the same conventions as the main README.

The setup flow currently:

- checks JDK 17+, supported Node LTS/npm and the Maven wrapper without changing Git versions
- starts with no custom apps; preserves and builds only explicitly installed apps
- builds the Spring Boot server with tests enabled (explicit `--skip-tests` escape hatch)
- installs exact client dependencies with `npm ci`, including the lockfile's Vant Flow version
- verifies the development desk build

This command prepares the workspace. It does not start the backend or Angular dev server.

`up` prepares and launches both services in explicit, loopback-only local development mode, with readiness checks. `--no-setup` resumes existing artifacts. A repeated `up` reuses two tracked healthy services. Partial stacks require `up --no-setup` or `down` before rebuilding. Occupied untracked ports and mismatched process identities are errors, not an invitation to kill another service.

`status` reports process and readiness separately. `down` stops tracked processes and retains workspace data. Logs are under `.baobab/logs`. Windows launches background processes without visible helper windows. Default server settings do not trust development actor headers; only the explicit local/test profiles do. Do not expose local mode over the network.

### `baobab app create`

The create flow supports both flags and interactive prompts.

If you run it without flags, the CLI will ask for:

- app name
- app description
- Java module path such as `com.baobab.lending`
- general notes for the app/module
- optional display label

The scaffold currently creates:

- `baobab-apps/baobab-<slug>/`
- `pom.xml`
- `README.md`
- `src/main/resources/baobab-app.json`
- `src/main/resources/baobab/metadata/`
- starter Java package roots for `document` and `service`

### `baobab app install`

Installs an app from a local module path or packaged zip into the current Baobab workspace.

The install flow:

- materializes the app under `baobab-apps/`
- updates `.baobab/installed-apps.json`
- updates the app manifest install state
- builds selected app modules through a temporary reactor, without editing the framework POM
- can build the installed module with `--build`

### `baobab app package`

Packages an app into a portable zip that can be installed into another Baobab workspace.

```bash
baobab app package baobab-task
```

### `baobab engine build/start/stop/restart/status`

Controls the local Baobab engine. `engine build` packages the Spring Boot server, and `engine start` launches the built jar with the current workspace root passed to the runtime.

```bash
baobab engine build
baobab engine start
baobab engine status
```

### `baobab engine mode`

Switches the local runtime mode between `builder` and `live`.

```bash
baobab engine mode builder
baobab engine mode live
```

### `baobab backup create`

The backup flow currently targets the entire Baobab PostgreSQL database as one snapshot.

Output:

- one compressed `.zip` archive under `.baobab/backups/`
- one SQL dump inside the archive
- one JSON manifest inside the archive

Resolution order for database config:

1. explicit command flags
2. `BAOBAB_DATASOURCE_*` environment variables
3. `baobab-server/src/main/resources/application-local.yml`
4. `baobab-server/src/main/resources/application-dev.yml`
5. `baobab-server/src/main/resources/application.yml`
6. interactive prompt fallback

Current requirements:

- PostgreSQL JDBC URL
- `pg_dump` available on `PATH`

This is intentionally a full-platform snapshot for now, not a per-app export.

### `baobab backup restore`

Restores a backup created by `baobab backup create`.

```bash
baobab backup restore path/to/backup.zip
```
# Release 0.1.3 deployment

Minimum Python version is 3.10. Use `baobab --version` to identify the installed
CLI and its interpreter when a command appears missing. Update the wheel in the
same venv that owns your `baobab` entry point.

For an IP/port deployment through existing Nginx, see
[the prefix deployment guide](../site-docs/docs/NGINX-PREFIX-DEPLOYMENT.md).
In a stopped compiled runtime, `baobab runtime configure --context-path /baobab`
sets the CLI-managed URL mount. Systemd must also read the matching external
`server.servlet.context-path` property. No frontend rebuild is needed to choose
the mount.

## Continuous integration

Framework verification runs automatically on pushes to `main` only; other branches
and pull requests do not trigger it. Manual runs remain available. Superseded runs
on the same ref are cancelled. CLI test discovery must include `-t baobab-cli`
when run from the repository root so shared `tests.*` fixtures resolve consistently.
Windows Maven bootstrap clears the inherited PowerShell module search path for
its child process, allowing Windows PowerShell to find its own Utility/Archive
cmdlets even when called from a PowerShell 7 runner. Local verification: 100 CLI
tests passed on Ubuntu and Windows (six Linux-only skips on Windows); a cold
Maven 3.9.11 download/resolution passed with a deliberately invalid inherited
module path. Remote GitHub execution still requires committing/pushing the changes.
