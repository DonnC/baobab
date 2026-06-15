# CLI Reference

The Baobab CLI is a Python-first operational tool for workspace and engine workflows.

## Why Python

- predictable local scripting
- easy virtualenv setup
- simpler cross-platform operator tooling
- fast iteration for scaffolding and maintenance

## Current command areas

- `doctor`
- `app`
- `backup`
- `engine`

## Important current commands

### `baobab doctor`

Checks local prerequisites and workspace health.

### `baobab app list`

Lists discovered apps in the current workspace.

### `baobab app create`

Interactive app scaffold.

Prompts currently support:

- app name
- app description
- Java module path
- notes
- optional display label

### `baobab app install`

Install flow exists in the command tree and should be treated as the workspace-aware app installation entry point.

Conceptually it should:

1. resolve app package or source bundle
2. copy/install it into the runtime workspace
3. register installed app state
4. ensure metadata and resources are visible
5. restart or prompt for restart
6. let server boot process apply changelogs and runtime schema prep

### `baobab backup create`

Creates one compressed full-system snapshot.

Current behavior:

- backs up the database
- can optionally include `.baobab/files`
- writes a single `.zip` artifact

### `baobab backup restore`

Restores a backup artifact and restores files if the archive contains them.

### `baobab engine status`

Shows engine runtime state.

## venv usage

Windows:

```powershell
cd baobab-cli
.\.venv\Scripts\python.exe .\baobab.py --help
```

## Future commands

Useful future commands include:

- `baobab migrate run`
- `baobab logs tail`
- `baobab app enable`
- `baobab app disable`
- `baobab config show`
- `baobab desk open`

