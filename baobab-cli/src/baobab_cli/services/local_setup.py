from __future__ import annotations

from dataclasses import dataclass
from pathlib import Path

from baobab_cli.services.app_install import find_app_manifest, install_app_from_path
from baobab_cli.services.git_runtime import GitSyncResult, sync_workspace_repo
from baobab_cli.services.installed_apps_state import load_installed_apps_state
from baobab_cli.services.maven import build_modules
from baobab_cli.services.node_runtime import run_npm
from baobab_cli.services.workspace import Workspace


VANT_PACKAGE_TAG = "baobab"
TASK_APP_ARTIFACT = "baobab-task"
TASK_APP_ID = "task"


@dataclass(frozen=True)
class LocalSetupResult:
    workspace_root: Path
    git_sync: GitSyncResult
    task_app_installed: bool
    server_built: bool
    vant_installed: bool
    client_dependencies_installed: bool


def run_local_setup(workspace: Workspace) -> LocalSetupResult:
    git_sync = sync_workspace_repo(workspace.root)
    ensure_task_app_installed(workspace)
    build_modules(workspace, ["baobab-server"], skip_tests=True)
    run_npm(["install"], cwd=workspace.root / "baobab-client")
    run_npm(["install", f"vant-flow@{VANT_PACKAGE_TAG}"], cwd=workspace.root / "baobab-client")

    return LocalSetupResult(
        workspace_root=workspace.root,
        git_sync=git_sync,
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
