from __future__ import annotations

from dataclasses import dataclass
from pathlib import Path
import os


@dataclass(frozen=True)
class Workspace:
    root: Path
    apps_dir: Path
    core_dir: Path
    server_dir: Path
    maven_wrapper: Path
    config_dir: Path
    state_dir: Path
    backups_dir: Path
    files_dir: Path


def find_root(target: Path | None = None) -> tuple[Path, bool]:
    """Resolve the nearest workspace boundary; never fall back to the CLI install path."""
    start = (target or Path.cwd()).expanduser().resolve()
    candidates = [start] if target is not None else [start, *start.parents]
    for root in candidates:
        if (root / '.baobab/production-runtime.json').is_file():
            return root, True
        if (root / 'baobab-core').is_dir() and (root / 'baobab-server').is_dir() and (root / 'pom.xml').is_file():
            return root, False
    raise ValueError('Not inside a Baobab workspace/runtime. Change directory or supply --target.')


def resolve_workspace(target: Path | None = None) -> Workspace:
    root, production = find_root(target)
    if production:
        raise ValueError('This is a compiled runtime; use runtime commands, not source/development operations.')
    apps_dir = root / "baobab-apps"
    core_dir = root / "baobab-core"
    server_dir = root / "baobab-server"
    maven_wrapper = resolve_maven_wrapper(root)
    config_dir = root / ".baobab"
    state_dir = root / ".baobab" / "state"
    backups_dir = root / ".baobab" / "backups"
    files_dir = root / ".baobab" / "files"
    config_dir.mkdir(parents=True, exist_ok=True)
    state_dir.mkdir(parents=True, exist_ok=True)
    backups_dir.mkdir(parents=True, exist_ok=True)
    files_dir.mkdir(parents=True, exist_ok=True)

    if not apps_dir.exists() or not core_dir.exists() or not server_dir.exists():
        raise RuntimeError(f"{root} does not look like a Baobab workspace")

    return Workspace(
        root=root,
        apps_dir=apps_dir,
        core_dir=core_dir,
        server_dir=server_dir,
        maven_wrapper=maven_wrapper,
        config_dir=config_dir,
        state_dir=state_dir,
        backups_dir=backups_dir,
        files_dir=files_dir,
    )


def resolve_maven_wrapper(root: Path) -> Path:
    candidates = [root / ("mvnw.cmd" if os.name == "nt" else "mvnw")]
    for candidate in candidates:
        if candidate.exists():
            return candidate
    return candidates[0]
