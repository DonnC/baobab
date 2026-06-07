# Baobab CLI Command Design

## Tooling Choice

`Typer` is the best fit for `baobab-cli` right now.

Why:

- it is purpose-built for Python CLIs with typed parameters and automatic conversion
- it supports multi-command and nested command structures cleanly
- it keeps the code readable enough for fast internal iteration
- it is a strong fit for a command tree like `baobab app ...` and `baobab engine ...`

The underlying CLI shape is still aligned with the long-proven Click model of commands, groups, and context, but Typer gives a more ergonomic authoring layer for Baobab’s use case.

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

- confirm Python, Java, and Maven prerequisites
- confirm the current folder is a Baobab workspace
- confirm `baobab-apps`, `baobab-core`, and `baobab-server` exist

How it works:

- inspect local paths
- inspect executable availability
- report findings in a structured terminal table

### `baobab app list`

Purpose:

- show app modules currently present in the workspace

How it works:

- scan `baobab-apps/*/src/main/resources/baobab-app.json`
- parse manifest metadata
- print a concise summary

### `baobab app create`

Purpose:

- scaffold a new Baobab app module

How it should work:

- create `baobab-apps/baobab-<name>/`
- generate `pom.xml`
- generate `src/main/resources/baobab-app.json`
- generate starter metadata and package structure
- optionally register the module in the root Maven reactor if that becomes part of workspace conventions

### `baobab app install`

Purpose:

- install or register an app into the local workspace

How it should work later:

- support local path install first
- later support git/url/package-source install
- validate manifest compatibility before copying or linking files

### `baobab app delete`

Purpose:

- remove an app module from the local workspace

How it should work:

- require explicit confirmation unless `--force`
- verify target stays inside `baobab-apps/`
- optionally preserve a backup/export mode later

### `baobab engine start`

Purpose:

- start the Baobab server locally

How it should work:

- build the command from workspace conventions
- likely run the Baobab server through Maven initially
- capture pid and command metadata in a local state file
- stream logs or detach based on flags

### `baobab engine stop`

Purpose:

- stop the locally tracked Baobab engine process

How it should work:

- read process metadata from CLI state
- terminate gracefully first
- force kill only on explicit escalation

### `baobab engine restart`

Purpose:

- stop then start using the tracked runtime configuration

How it should work:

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
- `services/` for reusable workspace, manifest, and process logic
- one small `AppContext` object for resolved workspace paths

### State

Use a local state file for CLI-owned runtime metadata:

- `.baobab/state/engine.json`

That file should only track CLI-owned local process state, not authoritative business data.

## Future Commands

- `baobab app enable`
- `baobab app disable`
- `baobab app verify`
- `baobab engine logs`
- `baobab engine openapi`
- `baobab migrate run`
- `baobab migrate status`
- `baobab shell`
- `baobab desk open`

## Source Notes

- Typer docs show a natural fit for multi-command and nested subcommand CLIs.
- Click docs still define the fundamental command/group/context model that informs the command structure.
- Python’s `venv` docs still recommend `python -m venv` and disposable `.venv` directories for isolated project environments.

Sources:

- [Typer SubCommands - Command Groups](https://typer.tiangolo.com/tutorial/subcommands/)
- [Typer Commands](https://typer.tiangolo.com/tutorial/commands/)
- [Click Commands and Groups](https://click.palletsprojects.com/en/stable/commands-and-groups/)
- [Python `venv` documentation](https://docs.python.org/3.14/library/venv.html)
