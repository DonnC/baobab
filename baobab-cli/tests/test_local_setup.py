from __future__ import annotations

import json
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

from baobab_cli.services.installed_apps_state import load_installed_apps_state
from baobab_cli.services.git_runtime import GitSyncResult
from baobab_cli.services.local_setup import run_local_setup
from baobab_cli.services.workspace import Workspace


class LocalSetupServiceTest(unittest.TestCase):

    def test_run_local_setup_installs_task_app_and_executes_expected_steps(self) -> None:
        with tempfile.TemporaryDirectory() as temp_dir:
            parent = Path(temp_dir) / "workspace"
            workspace = build_workspace(parent / "baobab")
            create_task_app_module(workspace)

            with (
                patch("baobab_cli.services.local_setup.sync_workspace_repo") as sync_workspace_repo_mock,
                patch("baobab_cli.services.local_setup.build_modules") as build_modules_mock,
                patch("baobab_cli.services.local_setup.run_npm") as run_npm_mock,
            ):
                sync_workspace_repo_mock.return_value = GitSyncResult(
                    attempted=True,
                    updated=False,
                    skipped_reason=None,
                )
                result = run_local_setup(workspace)

            state = load_installed_apps_state(workspace)
            self.assertTrue(any(app.app_id == "task" and app.installed for app in state.apps))
            self.assertIsNotNone(result.git_sync)
            build_modules_mock.assert_called_once_with(workspace, ["baobab-server"], skip_tests=True)
            self.assertEqual(
                [
                    (("install",), workspace.root / "baobab-client"),
                    (("install", "vant-flow@baobab"), workspace.root / "baobab-client"),
                ],
                [(tuple(call.args[0]), call.kwargs["cwd"]) for call in run_npm_mock.call_args_list],
            )
            sync_workspace_repo_mock.assert_called_once_with(workspace.root)


def build_workspace(root: Path) -> Workspace:
    apps_dir = root / "baobab-apps"
    core_dir = root / "baobab-core"
    server_dir = root / "baobab-server"
    client_dir = root / "baobab-client"
    config_dir = root / ".baobab"
    state_dir = config_dir / "state"
    backups_dir = config_dir / "backups"
    files_dir = config_dir / "files"
    for path in [apps_dir, core_dir, server_dir, client_dir, state_dir, backups_dir, files_dir]:
        path.mkdir(parents=True, exist_ok=True)
    (root / "pom.xml").write_text("<project>\n    <modules>\n    </modules>\n</project>\n", encoding="utf-8")
    return Workspace(
        root=root,
        apps_dir=apps_dir,
        core_dir=core_dir,
        server_dir=server_dir,
        maven_wrapper=root / "mvnw.cmd",
        config_dir=config_dir,
        state_dir=state_dir,
        backups_dir=backups_dir,
        files_dir=files_dir,
    )


def create_task_app_module(workspace: Workspace) -> None:
    app_dir = workspace.apps_dir / "baobab-task" / "src" / "main" / "resources"
    app_dir.mkdir(parents=True, exist_ok=True)
    (app_dir / "baobab-app.json").write_text(
        json.dumps(
            {
                "app_id": "task",
                "app_name": "baobab-task",
                "app_label": "Task",
                "package_name": "com.baobab.task",
                "artifact_id": "baobab-task",
                "version": "0.1.0",
                "installed": False,
                "enabled": False,
            },
            indent=2,
        ) + "\n",
        encoding="utf-8",
    )
