"""Sample records an app ships so people have something to explore. The server loads them once per workspace,
the next time it starts after someone asks for them; uninstalling the app removes them with its other data."""
from __future__ import annotations

from pathlib import Path
import zipfile

from baobab_cli.services.installed_apps_state import load_installed_apps_state, upsert_installed_app
from baobab_cli.services.workspace import Workspace

SOURCE_DIRECTORY = "src/main/resources/baobab/data/sample"
JAR_PREFIX = "baobab/data/sample/"


def ships_sample_data(module_dir: Path) -> bool:
    """Whether the app has sample data files, in its source folder or in its compiled jar."""
    if any((module_dir / SOURCE_DIRECTORY).glob("*.json")):
        return True
    for jar in module_dir.glob("*.jar"):
        with zipfile.ZipFile(jar) as archive:
            if any(name.startswith(JAR_PREFIX) and name.endswith(".json") for name in archive.namelist()):
                return True
    return False


def set_sample_data(workspace: Workspace, app_id: str, wanted: bool) -> None:
    """Record whether the app's sample records are wanted; the server acts on it at its next start."""
    entry = next((app for app in load_installed_apps_state(workspace).apps if app.app_id == app_id), None)
    if entry is None or not entry.installed:
        raise ValueError(f"App {app_id} is not installed.")
    if wanted and not ships_sample_data(workspace.apps_dir / entry.artifact_id):
        raise ValueError(f"App {app_id} ships no sample data.")
    upsert_installed_app(workspace, entry.app_id, entry.artifact_id, enabled=entry.enabled, installed=entry.installed,
                         sample_data=wanted)
