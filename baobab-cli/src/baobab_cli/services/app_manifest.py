from __future__ import annotations

import json
from dataclasses import dataclass
from pathlib import Path

from baobab_cli.services.workspace import Workspace


@dataclass(frozen=True)
class AppManifest:
    app_id: str
    app_name: str
    app_label: str
    artifact_id: str
    version: str
    enabled: bool
    package_name: str
    description: str
    notes: str
    manifest_path: Path


def discover_apps(workspace: Workspace) -> list[AppManifest]:
    manifests: list[AppManifest] = []
    for manifest_path in sorted(workspace.apps_dir.glob("*/src/main/resources/baobab-app.json")):
        payload = json.loads(manifest_path.read_text(encoding="utf-8"))
        manifests.append(
            AppManifest(
                app_id=payload["app_id"],
                app_name=payload["app_name"],
                app_label=payload.get("app_label", payload["app_name"]),
                artifact_id=payload["artifact_id"],
                version=payload["version"],
                enabled=bool(payload.get("enabled", False)),
                package_name=payload.get("package_name", ""),
                description=payload.get("description", ""),
                notes=payload.get("notes", ""),
                manifest_path=manifest_path,
            )
        )
    return manifests
