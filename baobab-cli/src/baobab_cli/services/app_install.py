from __future__ import annotations

import json
import os
import shutil
import tempfile
import zipfile
from dataclasses import dataclass
from pathlib import Path

from baobab_cli.services import app_dependencies
from baobab_cli.services.app_manifest import AppManifest
from baobab_cli.services.installed_apps_state import remove_installed_app, uninstall_installed_app, upsert_installed_app
from baobab_cli.services.workspace import Workspace


@dataclass(frozen=True)
class InstalledAppResult:
    app_id: str
    artifact_id: str
    module_dir: Path


@dataclass(frozen=True)
class PackagedAppResult:
    app_id: str
    artifact_id: str
    output_file: Path


def install_app_from_path(workspace: Workspace, source: str) -> InstalledAppResult:
    source_path = Path(source).expanduser().resolve()
    if not source_path.exists():
        raise ValueError(f"App source path does not exist: {source_path}")

    if source_path.is_file() and source_path.suffix.lower() == ".zip":
        with tempfile.TemporaryDirectory(prefix="baobab-app-install-") as temp_dir:
            extracted_root = Path(temp_dir)
            with zipfile.ZipFile(source_path, "r") as archive:
                archive.extractall(extracted_root)
            module_dir, payload = resolve_packaged_module(extracted_root)
            return install_materialized_module(workspace, module_dir, payload)

    module_dir = source_path if source_path.is_dir() else source_path.parent
    manifest_path = module_dir / "src" / "main" / "resources" / "baobab-app.json"
    if not manifest_path.exists():
        raise ValueError(f"App manifest was not found at {manifest_path}")
    payload = json.loads(manifest_path.read_text(encoding="utf-8"))
    return install_materialized_module(workspace, module_dir, payload)


def package_app(workspace: Workspace, app_name: str, output: Path | None = None) -> PackagedAppResult:
    manifest = find_app_manifest(workspace, app_name)
    module_dir = manifest.manifest_path.parents[3]
    output_file = output or workspace.backups_dir / f"{manifest.artifact_id}-{manifest.version}.zip"
    output_file = ensure_unique_path(output_file.expanduser().resolve())
    output_file.parent.mkdir(parents=True, exist_ok=True)

    with zipfile.ZipFile(output_file, "w", compression=zipfile.ZIP_DEFLATED) as archive:
        excluded = {"node_modules", ".angular", "dist", "target", ".git", ".venv", "__pycache__"}
        for directory, subdirectories, filenames in os.walk(module_dir):
            # Prune before traversal: don't walk hundreds of thousands of dependency/cache files.
            subdirectories[:] = sorted(name for name in subdirectories if name not in excluded
                                       and not (Path(directory) / name).is_symlink())
            for filename in sorted(filenames):
                path = Path(directory) / filename
                if path.is_symlink() or filename == ".baobab-proxy.json" or filename.startswith(".env"):
                    continue
                arcname = Path(manifest.artifact_id) / path.relative_to(module_dir)
                archive.write(path, arcname=str(arcname).replace("\\", "/"))

    return PackagedAppResult(
        app_id=manifest.app_id,
        artifact_id=manifest.artifact_id,
        output_file=output_file,
    )


def uninstall_app(workspace: Workspace, app_name: str) -> AppManifest:
    manifest = find_app_manifest(workspace, app_name)
    require_no_dependents(workspace, manifest)
    uninstall_installed_app(workspace, manifest.app_id)
    update_manifest_install_state(manifest.manifest_path.parents[3], installed=False, enabled=False)
    return manifest


def delete_app(workspace: Workspace, app_name: str) -> AppManifest:
    manifest = find_app_manifest(workspace, app_name)
    module_dir = manifest.manifest_path.parents[3]
    verify_managed_app_path(workspace, module_dir)
    require_no_dependents(workspace, manifest)
    remove_installed_app(workspace, manifest.app_id)
    remove_root_module(workspace.root / "pom.xml", f"baobab-apps/{manifest.artifact_id}")
    shutil.rmtree(module_dir)
    return manifest


def require_no_dependents(workspace: Workspace, manifest: AppManifest) -> None:
    current = app_dependencies.enabled_manifests(workspace)
    app_dependencies.check(app_dependencies.resulting_set(current, remove={manifest.app_id}),
                           'Uninstall the dependent apps first.')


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


def install_materialized_module(
    workspace: Workspace,
    module_dir: Path,
    payload: dict[str, object],
) -> InstalledAppResult:
    artifact_id = str(payload["artifact_id"])
    app_id = str(payload["app_id"])
    target_dir = workspace.apps_dir / artifact_id
    current = app_dependencies.enabled_manifests(workspace)
    app_dependencies.check(app_dependencies.resulting_set(current, add=[payload]),
                           'Install the required apps first.')

    if target_dir.resolve() != module_dir.resolve():
        if target_dir.exists():
            raise ValueError(f"Target app already exists in workspace: {target_dir}")
        shutil.copytree(module_dir, target_dir)
        module_dir = target_dir

    upsert_installed_app(workspace, app_id, artifact_id, enabled=True, installed=True)
    update_manifest_install_state(module_dir, installed=True, enabled=True)
    return InstalledAppResult(app_id=app_id, artifact_id=artifact_id, module_dir=module_dir)


def resolve_packaged_module(extracted_root: Path) -> tuple[Path, dict[str, object]]:
    manifests = sorted(extracted_root.glob("*/src/main/resources/baobab-app.json"))
    if len(manifests) != 1:
        raise ValueError("App package must contain exactly one baobab-app.json manifest.")
    manifest_path = manifests[0]
    payload = json.loads(manifest_path.read_text(encoding="utf-8"))
    return manifest_path.parents[3], payload


def ensure_unique_path(path: Path) -> Path:
    if not path.exists():
        return path
    counter = 1
    while True:
        candidate = path.with_name(f"{path.stem}_{counter}{path.suffix}")
        if not candidate.exists():
            return candidate
        counter += 1


def remove_root_module(pom_path: Path, module_name: str) -> None:
    source = pom_path.read_text(encoding="utf-8")
    marker = f"        <module>{module_name}</module>\n"
    if marker in source:
        pom_path.write_text(source.replace(marker, "", 1), encoding="utf-8")
        return
    compact_marker = f"<module>{module_name}</module>"
    if compact_marker in source:
        pom_path.write_text(source.replace(compact_marker, "", 1), encoding="utf-8")


def verify_managed_app_path(workspace: Workspace, module_dir: Path) -> None:
    resolved_module_dir = module_dir.resolve()
    resolved_apps_dir = workspace.apps_dir.resolve()
    if resolved_apps_dir not in resolved_module_dir.parents:
        raise ValueError(f"Refusing to remove unmanaged app path: {module_dir}")
