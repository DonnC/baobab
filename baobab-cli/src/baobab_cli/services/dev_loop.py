"""Watch a clone's backend sources and rebuild and restart the local backend when they change.

Desk already reloads itself through the Angular dev server, so only the Java side is handled here.
Apps are loaded from their target/classes at runtime, so an app-only change compiles that app
without repackaging the server.
"""
from __future__ import annotations

import time
from dataclasses import dataclass
from pathlib import Path
from typing import Callable

from baobab_cli.services.installed_apps_state import load_installed_apps_state
from baobab_cli.services.workspace import Workspace

SERVER = "baobab-server"
WATCHED_SUFFIXES = {".java", ".json", ".xml", ".yml", ".yaml", ".properties", ".sql"}
# Staged portal builds and build output change during builds themselves; never react to them.
IGNORED_PARTS = {"target", "node_modules", ".angular", "dist", "portals"}


@dataclass(frozen=True)
class DevCycle:
    modules: tuple[str, ...]
    succeeded: bool
    message: str


def watched_modules(workspace: Workspace) -> dict[str, list[Path]]:
    """Source roots per build target: the server (with core) and each installed, enabled app."""
    modules = {SERVER: [workspace.core_dir / "src/main", workspace.server_dir / "src/main",
                        workspace.core_dir / "pom.xml", workspace.server_dir / "pom.xml"]}
    for app in load_installed_apps_state(workspace).apps:
        if app.installed and app.enabled and (workspace.apps_dir / app.artifact_id / "src/main").is_dir():
            module = workspace.apps_dir / app.artifact_id
            modules[f"baobab-apps/{app.artifact_id}"] = [module / "src/main", module / "pom.xml"]
    return modules


def snapshot(paths: list[Path]) -> dict[Path, float]:
    stamps = {}
    for root in paths:
        candidates = [root] if root.is_file() else root.rglob("*") if root.is_dir() else []
        for path in candidates:
            if path.suffix in WATCHED_SUFFIXES and path.is_file() and not IGNORED_PARTS & set(path.parts):
                try:
                    stamps[path] = path.stat().st_mtime_ns
                except OSError:
                    continue  # Deleted between listing and stat; the next snapshot sees it.
    return stamps


def changed_modules(before: dict[str, dict[Path, float]], after: dict[str, dict[Path, float]]) -> list[str]:
    return [module for module in after if before.get(module) != after[module]]


def run_dev(
    workspace: Workspace,
    *,
    build: Callable[[Workspace, list[str]], None],
    restart: Callable[[Workspace], None],
    report: Callable[[DevCycle], None] = lambda cycle: None,
    interval: float = 1.0,
    settle: float = 1.0,
    should_stop: Callable[[], bool] = lambda: False,
) -> None:
    """Poll until stopped. A failed build or restart is reported and the loop waits for the next change."""
    modules = watched_modules(workspace)
    current = {module: snapshot(paths) for module, paths in modules.items()}
    while not should_stop():
        time.sleep(interval)
        latest = {module: snapshot(paths) for module, paths in modules.items()}
        changed = changed_modules(current, latest)
        if not changed:
            continue
        # Let editors and the Desk form builder finish writing before building.
        while True:
            time.sleep(settle)
            settled = {module: snapshot(paths) for module, paths in modules.items()}
            if settled == latest:
                break
            changed = sorted(set(changed) | set(changed_modules(latest, settled)))
            latest = settled
        current = latest
        # The server build includes core; an app-only change never repackages the server.
        targets = sorted(changed, key=lambda module: module == SERVER)
        try:
            build(workspace, targets)
            restart(workspace)
        except ValueError as error:
            report(DevCycle(tuple(targets), False, str(error)))
            continue
        report(DevCycle(tuple(targets), True, "Backend restarted"))
