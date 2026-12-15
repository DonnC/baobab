from __future__ import annotations

import json
from dataclasses import dataclass
from pathlib import Path

from baobab_cli.services.workspace import Workspace

STATE_FILE_NAME = "installed-apps.json"
STATE_VERSION = 1


@dataclass(frozen=True)
class InstalledAppEntry:
    app_id: str
    artifact_id: str
    enabled: bool
    installed: bool
    install_order: int
    # Someone asked for the app's sample records; the server loads them once per workspace.
    sample_data: bool = False


@dataclass(frozen=True)
class InstalledAppsState:
    version: int
    apps: list[InstalledAppEntry]


def state_path(workspace: Workspace) -> Path:
    return workspace.config_dir / STATE_FILE_NAME


def load_installed_apps_state(workspace: Workspace) -> InstalledAppsState:
    path = state_path(workspace)
    if not path.exists():
        return InstalledAppsState(version=STATE_VERSION, apps=[])
    payload = json.loads(path.read_text(encoding="utf-8"))
    apps = [
        InstalledAppEntry(
            app_id=app["app_id"],
            artifact_id=app["artifact_id"],
            enabled=bool(app.get("enabled", True)),
            installed=bool(app.get("installed", True)),
            install_order=int(app.get("install_order", 0)),
            sample_data=bool(app.get("sample_data", False)),
        )
        for app in payload.get("apps", [])
    ]
    return InstalledAppsState(version=int(payload.get("version", STATE_VERSION)), apps=apps)


def loaded_apps(workspace: Workspace) -> list[list]:
    """What a backend starting now would load. Kept with a running backend to tell when it needs a restart."""
    return [[app.app_id, app.artifact_id, app.install_order, app.sample_data]
            for app in load_installed_apps_state(workspace).apps if app.installed and app.enabled]


def save_installed_apps_state(workspace: Workspace, state: InstalledAppsState) -> None:
    payload = {
        "version": state.version,
        "apps": [
            {
                "app_id": app.app_id,
                "artifact_id": app.artifact_id,
                "enabled": app.enabled,
                "installed": app.installed,
                "install_order": app.install_order,
                **({"sample_data": True} if app.sample_data else {}),
            }
            for app in state.apps
        ],
    }
    path = state_path(workspace)
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(payload, indent=2) + "\n", encoding="utf-8")


def upsert_installed_app(
    workspace: Workspace,
    app_id: str,
    artifact_id: str,
    *,
    enabled: bool = True,
    installed: bool = True,
    sample_data: bool | None = None,
) -> InstalledAppsState:
    current = load_installed_apps_state(workspace)
    existing = [app for app in current.apps if app.app_id != app_id]
    install_order = max((app.install_order for app in current.apps), default=0) + 10
    previous = next((app for app in current.apps if app.app_id == app_id), None)
    existing.append(
        InstalledAppEntry(
            app_id=app_id,
            artifact_id=artifact_id,
            enabled=enabled,
            installed=installed,
            install_order=previous.install_order if previous else install_order,
            sample_data=(previous.sample_data if previous else False) if sample_data is None else sample_data,
        )
    )
    state = InstalledAppsState(version=STATE_VERSION, apps=sorted(existing, key=lambda app: app.install_order))
    save_installed_apps_state(workspace, state)
    return state


def uninstall_installed_app(workspace: Workspace, app_id: str) -> InstalledAppsState:
    current = load_installed_apps_state(workspace)
    updated = [
        InstalledAppEntry(
            app_id=app.app_id,
            artifact_id=app.artifact_id,
            enabled=False if app.app_id == app_id else app.enabled,
            installed=False if app.app_id == app_id else app.installed,
            install_order=app.install_order,
            # Uninstalling removes the app's records; installing it again asks afresh.
            sample_data=False if app.app_id == app_id else app.sample_data,
        )
        for app in current.apps
    ]
    state = InstalledAppsState(version=STATE_VERSION, apps=updated)
    save_installed_apps_state(workspace, state)
    return state


def remove_installed_app(workspace: Workspace, app_id: str) -> InstalledAppsState:
    current = load_installed_apps_state(workspace)
    updated = [app for app in current.apps if app.app_id != app_id]
    state = InstalledAppsState(version=STATE_VERSION, apps=updated)
    save_installed_apps_state(workspace, state)
    return state
