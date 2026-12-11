"""Watch a clone's backend sources and rebuild and restart the local backend when they change.

Desk already reloads itself through the Angular dev server, so only the Java side is handled here.
Apps are loaded from their target/classes at runtime, so an app-only change compiles that app
without repackaging the server.
"""
from __future__ import annotations

import hashlib
import os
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
# The server lists the files it writes itself (a Desk design save); it already runs with those changes.
SERVER_WRITES_LOG = ".baobab/dev/server-writes.log"
DELETED = "-"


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


def changed_files(before: dict[str, dict[Path, float]], after: dict[str, dict[Path, float]]) -> set[Path]:
    files: set[Path] = set()
    for module in set(before) | set(after):
        old, new = before.get(module, {}), after.get(module, {})
        files |= {path for path in set(old) | set(new) if old.get(path) != new.get(path)}
    return files


def file_hash(path: Path) -> str:
    try:
        return hashlib.sha256(path.read_bytes()).hexdigest()
    except (FileNotFoundError, IsADirectoryError):
        return DELETED


def server_writes(workspace: Workspace) -> set[tuple[str, str]]:
    """(hash, real path) of every file the running server wrote or deleted itself."""
    try:
        lines = (workspace.root / SERVER_WRITES_LOG).read_text(encoding="utf-8").splitlines()
    except OSError:
        return set()
    writes = set()
    for line in lines:
        digest, _, path = line.partition("\t")
        if path:
            writes.add((digest, os.path.realpath(path)))
    return writes


def written_by_server(workspace: Workspace, files: set[Path]) -> bool:
    """True when every changed file is exactly as the server left it, so nothing needs rebuilding."""
    if not files:
        return False
    writes = server_writes(workspace)
    return all((file_hash(path), os.path.realpath(path)) in writes for path in files)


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
    """Poll until stopped. A failed build or restart is reported and the loop waits for the next change.

    The app list is read on every poll, so an app created, installed or removed while this runs is picked up.
    """
    # A fresh list each session keeps it small; earlier writes are already in the baseline snapshot.
    (workspace.root / SERVER_WRITES_LOG).unlink(missing_ok=True)
    current = {module: snapshot(paths) for module, paths in watched_modules(workspace).items()}
    while not should_stop():
        time.sleep(interval)
        modules = watched_modules(workspace)
        latest = {module: snapshot(paths) for module, paths in modules.items()}
        changed = changed_modules(current, latest)
        removed = sorted(set(current) - set(latest))
        if removed and not changed:
            current = latest
            try:
                restart(workspace)
                report(DevCycle(tuple(removed), True, "App removed; backend restarted"))
            except ValueError as error:
                report(DevCycle(tuple(removed), False, str(error)))
            continue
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
        files = changed_files(current, latest)
        current = latest
        if written_by_server(workspace, files):
            report(DevCycle(tuple(sorted(changed)), True, "Saved from Desk; the running backend already has it"))
            continue
        # The server build includes core; an app-only change never repackages the server.
        targets = sorted(changed, key=lambda module: module == SERVER)
        try:
            build(workspace, targets)
            restart(workspace)
        except ValueError as error:
            report(DevCycle(tuple(targets), False, str(error)))
            continue
        report(DevCycle(tuple(targets), True, "Backend restarted"))
