# baobab-cli

`baobab` is the command-line tool for Baobab. The same command works in two places:

- **A clone** of the Baobab repository, where you develop the framework and your apps.
- **A packaged runtime** on a server, installed from compiled release ZIPs with no source, Maven or Node.

It finds the clone or runtime that contains your current folder, so commands work from anywhere inside it. Scripts can pass `--target` instead.

## Install

In a fresh clone, run once:

```bash
python baobab.py up
```

This creates the CLI's own virtual environment under `baobab-cli/.venv`, installs its dependencies and puts a `baobab` launcher on your PATH (`~/.local/bin` on Linux and WSL, the user WindowsApps folder on Windows). Set `BAOBAB_NO_COMMAND=1` to skip the launcher; `python baobab.py <command>` always works.

On servers, the Linux installer installs the CLI wheel and the `baobab` command. See [Install on Linux](../docs/operate/install.mdx).

## Commands

### Develop in a clone

| Command | What it does |
| --- | --- |
| `baobab up [--no-setup]` | Prepare (unless `--no-setup`) and start the backend and Desk on loopback. |
| `baobab dev` | Start, then rebuild only what changed (tests skipped) and restart the backend each time Java or metadata is saved. |
| `baobab down` | Stop the backend and Desk. Data, files and apps are kept. |
| `baobab setup [--skip-tests]` | Install locked dependencies, run backend tests and build. Starts nothing. |
| `baobab status` | Show running services and readiness. |
| `baobab logs [--lines N]` | Show recent backend and Desk logs. |
| `baobab doctor` | Check Java, Python, Node, the Maven wrapper and workspace layout. |

`up` reuses a healthy running stack, and restarts the backend when the installed apps changed since it started. A port already used by another process is an error; the CLI never stops processes it did not start. Local development trusts development identities, so never expose it on a network.

### Apps

| Command | What it does |
| --- | --- |
| `baobab app create [--depends-on APP]` | Scaffold an app in `baobab-apps/` as its own git repository. |
| `baobab app install <git-url\|folder\|release.zip>` | Clone: clone or copy the app into `baobab-apps/`, register and build it. Runtime: install a compiled release with backup and rehearsal. |
| `baobab app list` | List apps, versions, state and dependencies. |
| `baobab app uninstall APP` | Back up, then remove the app's tables, records and files. Its source stays. |
| `baobab app enable APP` | Turn an app on again. In a clone, the app must be in `baobab-apps/`. |
| `baobab app delete APP` | Uninstall, then remove the app's folder too. |

Dependencies between apps are declared in `baobab-app.json` and enforced by every command that changes the set of enabled apps. See [Depend on another app](../docs/build/documents.mdx#depend-on-another-app).

### Releases

| Command | What it does |
| --- | --- |
| `baobab release server --output PATH` | Clone: compile the server and Desk into a release ZIP. |
| `baobab release app APP --output PATH` | Clone: test and compile an app and its portals into a release ZIP. `PATH` is a `.zip` file or a folder. |
| `baobab release cli --output DIR` | Clone: build the CLI wheel for servers. |
| `baobab release setup FILE --target DIR` | Runtime: create a new runtime from a server release (used by the installer). |
| `baobab release verify --target DIR --portal APP/PORTAL` | Runtime: run an installed portal's browser workflow against a separate database. |
| `baobab release upgrade …` | Runtime: guarded PostgreSQL upgrades (`identity`, `prepare`, `rehearse`, `apply`, `accept`, `restore`). |

Existing runtimes change only through `release upgrade`. See [Updates and recovery](../docs/operate/updates.mdx).

### Operate a packaged runtime

| Command | What it does |
| --- | --- |
| `baobab start [--port N]` | Start the server with its configured process manager (CLI or systemd). |
| `baobab stop` | Stop the server. |
| `baobab restart` | Restart to apply configuration changes. |
| `baobab status [--check]` | Show owner, readiness and URL. `--check` fails unless the runtime is ready and its Desk, portal and protected API routes respond as expected. |
| `baobab logs [--lines N]` | Show recent logs, from the journal for systemd services. |
| `baobab runtime configure …` | Save the port, URL prefix and process manager while stopped. |

`start`, `stop` and `restart` apply only to packaged runtimes. In a clone they point you to `up` and `down`.

Operator settings live in `.baobab/operator.json`; application configuration stays in `.baobab/production.properties`. With systemd configured, commands control the unit and read its journal; they never start a second JVM.

### Backups

| Command | What it does |
| --- | --- |
| `baobab backup create` | Clone: archive the H2 or PostgreSQL database, optionally with files. Runtime: matched runtime, database, configuration and files snapshot (stop the runtime first). |
| `baobab backup restore PATH` | Clone: restore an archive. Runtime: restore a snapshot into a new folder with `--target`, left stopped. |

A runtime snapshot covers the whole runtime, not one app's rows, because apps share users, files and relations.

### Portals and tests

| Command | What it does |
| --- | --- |
| `baobab portal create\|register\|dev\|build\|stage\|test\|e2e …` | Develop and stage an app's Angular (or other SPA) portal. |
| `baobab test run` | Java and CLI regression tests. |
| `baobab test load …` | Locust load test against a disposable H2 or PostgreSQL server. |
| `baobab test benchmark …` | Compare lifecycle and lower-level write paths. |
| `baobab test upgrade …` | Reproduce a packaged PostgreSQL upgrade in a disposable container. |

See [load testing](../docs/reference/load-testing/README.md) for scenarios and reports.

Every command has `--help`.

## Development

The CLI is a Typer application. Commands in `src/baobab_cli/commands/` parse options and print results; `src/baobab_cli/services/` holds the logic and is what the tests exercise.

```bash
cd baobab-cli
.venv/bin/python -m unittest discover -s tests -t .        # Windows: .venv\Scripts\python.exe
```

From the repository root, `baobab test cli` runs the same suite.

Command principles:

- One command per task, and the computer does the work: prerequisites are checked, apps are built in dependency order, and backups are taken automatically.
- Checks come before changes. A command that cannot finish refuses before it stops a runtime or touches data.
- Clone and runtime commands never mix: a runtime never builds or clones source, and a clone never runs production lifecycle commands.
