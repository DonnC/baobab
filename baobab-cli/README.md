# baobab-cli

`baobab-cli` is the Python operator CLI for a Baobab workspace. It is meant to own the local developer and admin workflows that are predictable from the terminal, while richer day-to-day work can move into the Baobab desk UI.

## Why Python

This CLI is intentionally Python-first:

- predictable local scripting
- fast iteration
- easy packaging inside a virtual environment
- good cross-platform support for filesystem, process, and subprocess work
- strong modern CLI tooling with typed command definitions

The initial implementation uses `Typer`, with a command tree grouped by domain such as `app`, `engine`, and `doctor`.

## Status

Implemented now:

- `baobab doctor`
- `baobab app list`
- `baobab app create`
- `baobab backup create`
- `baobab engine status`

Scaffolded for next implementation:

- `baobab app install`
- `baobab app delete`
- `baobab engine start`
- `baobab engine stop`
- `baobab engine restart`

Planned later:

- `baobab app enable`
- `baobab app disable`
- `baobab app update`
- `baobab desk open`
- `baobab migrate run`
- `baobab logs tail`
- `baobab config show`
- `baobab plugin list`

## Project Layout

```text
baobab-cli/
  src/baobab_cli/
    commands/
    services/
    cli.py
    main.py
```

## venv Setup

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

See [docs/COMMAND-DESIGN.md](/C:/Users/DEVELOPER/Documents/Personal/Personal/Projects/baobab/baobab-cli/docs/COMMAND-DESIGN.md) for the detailed research notes and roadmap.

## Current Command Notes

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
