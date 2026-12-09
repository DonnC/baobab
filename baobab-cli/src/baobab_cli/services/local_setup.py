from __future__ import annotations

from dataclasses import dataclass
from pathlib import Path

from baobab_cli.services.installed_apps_state import load_installed_apps_state
from baobab_cli.services.maven import build_modules
from baobab_cli.services.node_runtime import run_npm
from baobab_cli.services.workspace import Workspace
from baobab_cli.services.prerequisites import check_prerequisites
from baobab_cli.services.portals import build_installed_portals


@dataclass(frozen=True)
class LocalSetupResult:
    workspace_root: Path
    installed_apps: tuple[str, ...]
    server_built: bool
    vant_installed: bool
    client_dependencies_installed: bool


def run_local_setup(workspace: Workspace, *, skip_tests: bool = False, examples=None, no_examples=False) -> LocalSetupResult:
    check_prerequisites(workspace)
    client = workspace.root / "baobab-client"
    if not (client / "package-lock.json").exists():
        raise ValueError("package-lock.json is required for reproducible client installation.")
    from baobab_cli.services.examples import select_examples
    select_examples(workspace, examples, skip=no_examples)
    # Desk dependencies come first: the server build packages the vant-flow skill from them
    # into the assistant's knowledge.
    print("Installing locked client dependencies...", flush=True)
    run_npm(["ci"], cwd=client)
    print("Building the framework and explicitly installed apps...", flush=True)
    build_installed_portals(workspace)
    # Apps are loaded at runtime, not Maven dependencies of the host. Build them first.
    installed_modules = [f"baobab-apps/{app.artifact_id}" for app in load_installed_apps_state(workspace).apps
                         if app.installed and app.enabled]
    build_modules(workspace, [*installed_modules, "baobab-server"], skip_tests=skip_tests)
    print("Verifying the desk build...", flush=True)
    run_npm(["run", "build", "--", "--configuration", "development"], cwd=client)

    return LocalSetupResult(
        workspace_root=workspace.root,
        installed_apps=tuple(app.app_id for app in load_installed_apps_state(workspace).apps if app.installed and app.enabled),
        server_built=True,
        vant_installed=True,
        client_dependencies_installed=True,
    )
