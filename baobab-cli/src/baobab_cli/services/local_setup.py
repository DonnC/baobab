from __future__ import annotations

from dataclasses import dataclass
from pathlib import Path

from baobab_cli.services.app_install import find_app_manifest, install_app_from_path
from baobab_cli.services.installed_apps_state import load_installed_apps_state
from baobab_cli.services.maven import build_modules
from baobab_cli.services.node_runtime import run_npm
from baobab_cli.services.workspace import Workspace
from baobab_cli.services.prerequisites import check_prerequisites
from baobab_cli.services.portals import build_installed_portals


TASK_APP_ARTIFACT = "baobab-task"
TASK_APP_ID = "task"


@dataclass(frozen=True)
class LocalSetupResult:
    workspace_root: Path
    task_app_installed: bool
    server_built: bool
    vant_installed: bool
    client_dependencies_installed: bool


def run_local_setup(workspace: Workspace, *, skip_tests: bool = False) -> LocalSetupResult:
    check_prerequisites(workspace)
    client = workspace.root / "baobab-client"
    if not (client / "package-lock.json").exists():
        raise ValueError("package-lock.json is required for reproducible client installation.")
    print("Installing the reference app and building the backend...", flush=True)
    ensure_task_app_installed(workspace)
    build_installed_portals(workspace)
    # Apps are loaded at runtime, not Maven dependencies of the host. Build them first.
    installed_modules = [f"baobab-apps/{app.artifact_id}" for app in load_installed_apps_state(workspace).apps
                         if app.installed and app.enabled]
    build_modules(workspace, [*installed_modules, "baobab-server"], skip_tests=skip_tests)
    print("Installing locked client dependencies and verifying the desk build...", flush=True)
    run_npm(["ci"], cwd=client)
    run_npm(["run", "build", "--", "--configuration", "development"], cwd=client)

    return LocalSetupResult(
        workspace_root=workspace.root,
        task_app_installed=True,
        server_built=True,
        vant_installed=True,
        client_dependencies_installed=True,
    )


def ensure_task_app_installed(workspace: Workspace) -> None:
    state = load_installed_apps_state(workspace)
    if any(app.app_id == TASK_APP_ID and app.installed for app in state.apps):
        return

    manifest = find_app_manifest(workspace, TASK_APP_ARTIFACT)
    install_app_from_path(workspace, str(manifest.manifest_path.parents[3]))
