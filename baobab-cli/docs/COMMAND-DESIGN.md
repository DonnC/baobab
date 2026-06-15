# Baobab CLI Command Design

## Tooling Choice

`Typer` is the best fit for `baobab-cli` right now.

Why:

- it is purpose-built for Python CLIs with typed parameters and automatic conversion
- it supports multi-command and nested command structures cleanly
- it keeps the code readable enough for fast internal iteration
- it is a strong fit for a command tree like `baobab app ...` and `baobab engine ...`

The underlying CLI shape is still aligned with the long-proven Click model of commands, groups, and context, but Typer gives a more ergonomic authoring layer for Baobab's use case.

## Runtime Model

`baobab-cli` should operate in two ways:

1. Workspace mode
   - direct filesystem work inside the repo
   - app scaffolding
   - manifest discovery
   - local process management

2. Engine mode
   - invoke the local Baobab server using subprocesses
   - inspect runtime health
   - later talk to the engine over HTTP for admin-safe operations

## Command Families

### `baobab doctor`

Purpose:

- confirm Python, Java, Maven, and `pg_dump` prerequisites
- confirm the current folder is a Baobab workspace
- confirm `baobab-apps`, `baobab-core`, and `baobab-server` exist

How it works now:

- inspect local paths
- inspect executable availability
- report findings in a structured terminal table

### `baobab app list`

Purpose:

- show app modules currently present in the workspace

How it works now:

- scan `baobab-apps/*/src/main/resources/baobab-app.json`
- parse manifest metadata including label, package name, description, and notes
- print a concise summary

### `baobab app create`

Purpose:

- scaffold a new Baobab app module

How it works now:

- support both explicit flags and interactive prompting
- collect:
  - app name
  - description
  - Java module path
  - app/module notes
  - optional display label
- create `baobab-apps/baobab-<slug>/`
- generate `pom.xml`
- generate `README.md`
- generate `src/main/resources/baobab-app.json`
- generate starter metadata and package structure
- register the module in the root Maven reactor

Current scaffold shape:

- `src/main/java/<package>/document`
- `src/main/java/<package>/service`
- `src/main/resources/baobab/metadata`
- `src/test/java/<package>`

### `baobab app install`

Purpose:

- install or register an app into the local workspace

How it works now:

- accepts either:
  - a local app module directory
  - a packaged app `.zip`
- resolves `src/main/resources/baobab-app.json`
- validates the manifest
- copies the app into `baobab-apps/<artifact-id>/` when needed
- updates `.baobab/installed-apps.json`
- updates the app manifest install state
- ensures the root Maven reactor includes the installed app module

What the engine does next:

- on server start, the installed app state is read in install order
- the app manifest is loaded
- Spring components from the app package are registered
- Baobab metadata and authoring schemas from the app are loaded
- app changelog files are replayed in sorted order
- the app then becomes visible to desk/runtime APIs

### `baobab app package`

Purpose:

- create a portable app artifact for installation into another Baobab workspace

How it works now:

- resolves an app from the workspace by app id, name, artifact, or label
- zips the whole app module directory
- writes the archive into `.baobab/backups/` by default unless an output path is given

### `baobab app delete`

Purpose:

- remove an app module from the local workspace

How it should work later:

- require explicit confirmation unless `--force`
- verify target stays inside `baobab-apps/`
- optionally preserve an export or backup mode

### `baobab backup create`

Purpose:

- create one compressed backup artifact for the entire Baobab PostgreSQL snapshot

How it works now:

- resolve database configuration from command flags first
- fall back to `BAOBAB_DATASOURCE_*` environment variables
- fall back to Baobab server YAML config
- prompt interactively if config is still incomplete
- execute `pg_dump` against the configured PostgreSQL database
- create a single `.zip` archive in `.baobab/backups/`

Archive contents:

- one SQL dump
- one JSON manifest describing the snapshot

Current constraints:

- PostgreSQL only
- requires `pg_dump` on `PATH`
- full snapshot only for now, not per-app backup

### `baobab engine start`

Purpose:

- start the Baobab server locally

How it should work later:

- build the command from workspace conventions
- likely run the Baobab server through Maven initially
- capture pid and command metadata in a local state file
- stream logs or detach based on flags

### `baobab engine stop`

Purpose:

- stop the locally tracked Baobab engine process

How it should work later:

- read process metadata from CLI state
- terminate gracefully first
- force kill only on explicit escalation

### `baobab engine restart`

Purpose:

- stop then start using the tracked runtime configuration

How it should work later:

- preserve the last known command
- re-run with the same profile/options unless overridden

### `baobab engine status`

Purpose:

- inspect whether the locally tracked engine is running

How it works now:

- inspect the CLI state file
- report configured command and whether a pid is currently known

## Recommended Implementation Approach

### Packaging

- `pyproject.toml`
- editable install during development
- isolated `.venv`

### Library stack

- `Typer` for command structure
- `Rich` for terminal output
- standard library for subprocess, pathlib, json, and config handling

### Internal architecture

- `commands/` for user-facing command groups
- `services/` for reusable workspace, manifest, process, and backup logic
- one small `Workspace` object for resolved workspace paths

### State

Use local state directories for CLI-owned metadata:

- `.baobab/state/engine.json`
- `.baobab/backups/`

Those locations should track CLI-owned operational state, not authoritative business data.

## Future Commands

- `baobab app enable`
- `baobab app disable`
- `baobab app verify`
- `baobab app install-git`
- `baobab backup restore`
- `baobab engine logs`
- `baobab engine openapi`
- `baobab migrate run`
- `baobab migrate status`
- `baobab shell`
- `baobab desk open`

## Source Notes

- Typer docs show a natural fit for multi-command and nested subcommand CLIs.
- Click docs still define the fundamental command/group/context model that informs the command structure.
- Python's `venv` docs still recommend `python -m venv` and disposable `.venv` directories for isolated project environments.

Sources:

- [Typer SubCommands - Command Groups](https://typer.tiangolo.com/tutorial/subcommands/)
- [Typer Commands](https://typer.tiangolo.com/tutorial/commands/)
- [Click Commands and Groups](https://click.palletsprojects.com/en/stable/commands-and-groups/)
- [Python `venv` documentation](https://docs.python.org/3.14/library/venv.html)
