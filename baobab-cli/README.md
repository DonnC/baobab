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
- `baobab engine status`

Scaffolded for next implementation:

- `baobab app create`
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
