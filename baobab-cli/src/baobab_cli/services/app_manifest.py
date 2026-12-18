from __future__ import annotations

import json
from dataclasses import dataclass
from pathlib import Path

from baobab_cli.services.installed_apps_state import load_installed_apps_state
from baobab_cli.services.workspace import Workspace


@dataclass(frozen=True)
class AppManifest:
    app_id: str
    app_name: str
    app_label: str
    artifact_id: str
    version: str
    enabled: bool
    installed: bool
    package_name: str
    description: str
    notes: str
    manifest_path: Path
    dependencies: tuple[str, ...] = ()
    author: str = ""
    author_email: str = ""


def discover_apps(workspace: Workspace) -> list[AppManifest]:
    install_state = load_installed_apps_state(workspace)
    state_by_app_id = {app.app_id: app for app in install_state.apps}
    manifests: list[AppManifest] = []
    for manifest_path in sorted(workspace.apps_dir.glob("*/src/main/resources/baobab-app.json")):
        payload = json.loads(manifest_path.read_text(encoding="utf-8"))
        state_entry = state_by_app_id.get(payload["app_id"])
        manifests.append(
            AppManifest(
                app_id=payload["app_id"],
                app_name=payload["app_name"],
                app_label=payload.get("app_label", payload["app_name"]),
                artifact_id=payload["artifact_id"],
                version=payload["version"],
                enabled=bool(state_entry.enabled if state_entry else payload.get("enabled", False)),
                installed=bool(state_entry.installed if state_entry else payload.get("installed", False)),
                package_name=payload.get("package_name", ""),
                description=payload.get("description", ""),
                notes=payload.get("notes", ""),
                manifest_path=manifest_path,
                dependencies=tuple(payload.get("dependencies") or ()),
                author=payload.get("author") or "",
                author_email=payload.get("author_email") or "",
            )
        )
    install_order = {app.app_id: app.install_order for app in install_state.apps}
    return sorted(manifests, key=lambda app: (install_order.get(app.app_id, 10_000), app.app_id))
