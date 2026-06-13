from __future__ import annotations

import json
import shutil
from dataclasses import dataclass
from pathlib import Path

from baobab_cli.services.app_manifest import AppManifest
from baobab_cli.services.installed_apps_state import uninstall_installed_app, upsert_installed_app
from baobab_cli.services.workspace import Workspace


@dataclass(frozen=True)
class InstalledAppResult:
    app_id: str
    artifact_id: str
    module_dir: Path


def install_app_from_path(workspace: Workspace, source: str) -> InstalledAppResult:
    source_path = Path(source).expanduser().resolve()
    if not source_path.exists():
        raise ValueError(f"App source path does not exist: {source_path}")

    module_dir = source_path if source_path.is_dir() else source_path.parent
    manifest_path = module_dir / "src" / "main" / "resources" / "baobab-app.json"
    if not manifest_path.exists():
        raise ValueError(f"App manifest was not found at {manifest_path}")

    payload = json.loads(manifest_path.read_text(encoding="utf-8"))
    artifact_id = payload["artifact_id"]
    app_id = payload["app_id"]
    target_dir = workspace.apps_dir / artifact_id

    if target_dir.resolve() != module_dir.resolve():
        if target_dir.exists():
            raise ValueError(f"Target app already exists in workspace: {target_dir}")
        shutil.copytree(module_dir, target_dir)
        module_dir = target_dir

    upsert_installed_app(workspace, app_id, artifact_id, enabled=True, installed=True)
    update_manifest_install_state(module_dir, installed=True, enabled=True)
    ensure_root_module(workspace.root / "pom.xml", f"baobab-apps/{artifact_id}")
    return InstalledAppResult(app_id=app_id, artifact_id=artifact_id, module_dir=module_dir)


def uninstall_app(workspace: Workspace, app_name: str) -> AppManifest:
    manifest = find_app_manifest(workspace, app_name)
    uninstall_installed_app(workspace, manifest.app_id)
    update_manifest_install_state(manifest.manifest_path.parents[3], installed=False, enabled=False)
    return manifest


def find_app_manifest(workspace: Workspace, app_name: str) -> AppManifest:
    from baobab_cli.services.app_manifest import discover_apps

    for manifest in discover_apps(workspace):
        if app_name in {manifest.app_id, manifest.app_name, manifest.artifact_id, manifest.app_label}:
            return manifest
    raise ValueError(f"App was not found in workspace: {app_name}")


def update_manifest_install_state(module_dir: Path, *, installed: bool, enabled: bool) -> None:
    manifest_path = module_dir / "src" / "main" / "resources" / "baobab-app.json"
    payload = json.loads(manifest_path.read_text(encoding="utf-8"))
    payload["installed"] = installed
    payload["enabled"] = enabled
    manifest_path.write_text(json.dumps(payload, indent=2) + "\n", encoding="utf-8")


def ensure_root_module(pom_path: Path, module_name: str) -> None:
    source = pom_path.read_text(encoding="utf-8")
    marker = f"<module>{module_name}</module>"
    if marker in source:
        return
    insertion = f"        {marker}\n"
    modules_close = "</modules>"
    if modules_close not in source:
        raise ValueError(f"Root pom does not contain <modules>: {pom_path}")
    updated = source.replace(modules_close, insertion + "    " + modules_close, 1)
    pom_path.write_text(updated, encoding="utf-8")
