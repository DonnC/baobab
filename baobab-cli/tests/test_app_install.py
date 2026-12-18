from __future__ import annotations

import json
import tempfile
import unittest
from pathlib import Path

from baobab_cli.services.app_install import delete_app, uninstall_app, install_app_from_path
from baobab_cli.services.installed_apps_state import load_installed_apps_state
from baobab_cli.services.workspace import Workspace


class AppInstallServiceTest(unittest.TestCase):
    def test_scaffold_registers_app_without_editing_framework_reactor(self):
        from baobab_cli.services.app_scaffold import scaffold_app
        with tempfile.TemporaryDirectory() as temp_dir:
            workspace = build_workspace(Path(temp_dir))
            pom = workspace.root / 'pom.xml'
            original = pom.read_bytes()
            created = scaffold_app(workspace, 'Independent', 'test fixture', 'com.example.independent', author='Ada Lovelace', author_email='ada@example.com')
            self.assertTrue((created.module_dir / 'pom.xml').is_file())
            self.assertEqual(original, pom.read_bytes())
            self.assertTrue(any(entry.app_id == 'independent' for entry in load_installed_apps_state(workspace).apps))
    def test_install_registers_app_without_editing_framework_reactor(self):
        with tempfile.TemporaryDirectory() as temp_dir:
            workspace = build_workspace(Path(temp_dir))
            app_dir = create_app_module(workspace, 'task', 'baobab-task')
            pom = workspace.root / 'pom.xml'
            pom.write_text('<project><modules><module>baobab-core</module></modules></project>')
            original = pom.read_bytes()
            install_app_from_path(workspace, str(app_dir))
            self.assertTrue(load_installed_apps_state(workspace).apps[0].installed)
            self.assertEqual(original, pom.read_bytes())

    def test_uninstall_marks_app_not_installed_but_keeps_files(self) -> None:
        with tempfile.TemporaryDirectory() as temp_dir:
            workspace = build_workspace(Path(temp_dir))
            app_dir = create_app_module(workspace, "task", "baobab-task")

            manifest = uninstall_app(workspace, "task")

            state = load_installed_apps_state(workspace)
            entry = next(app for app in state.apps if app.app_id == "task")
            self.assertFalse(entry.installed)
            self.assertFalse(entry.enabled)
            self.assertTrue(app_dir.exists())
            self.assertEqual("task", manifest.app_id)

    def test_delete_removes_state_files_and_root_module(self) -> None:
        with tempfile.TemporaryDirectory() as temp_dir:
            workspace = build_workspace(Path(temp_dir))
            app_dir = create_app_module(workspace, "task", "baobab-task")

            manifest = delete_app(workspace, "task")

            state = load_installed_apps_state(workspace)
            self.assertEqual([], state.apps)
            self.assertFalse(app_dir.exists())
            pom_text = (workspace.root / "pom.xml").read_text(encoding="utf-8")
            self.assertNotIn("<module>baobab-apps/baobab-task</module>", pom_text)
            self.assertEqual("task", manifest.app_id)

    def test_delete_refuses_the_example_the_server_tests_use(self) -> None:
        with tempfile.TemporaryDirectory() as temp_dir:
            workspace = build_workspace(Path(temp_dir))
            app_dir = create_app_module(workspace, "task", "baobab-task")
            (workspace.root / "baobab-server" / "pom.xml").write_text(
                "<project><dependencies><dependency><artifactId>baobab-task</artifactId>"
                "</dependency></dependencies></project>", encoding="utf-8")

            with self.assertRaisesRegex(ValueError, "Uninstall it instead"):
                delete_app(workspace, "task")
            self.assertTrue(app_dir.exists())


def build_workspace(root: Path) -> Workspace:
    apps_dir = root / "baobab-apps"
    core_dir = root / "baobab-core"
    server_dir = root / "baobab-server"
    config_dir = root / ".baobab"
    state_dir = config_dir / "state"
    backups_dir = config_dir / "backups"
    files_dir = config_dir / "files"
    for path in [apps_dir, core_dir, server_dir, state_dir, backups_dir, files_dir]:
        path.mkdir(parents=True, exist_ok=True)
    (root / "pom.xml").write_text(
        "<project>\n    <modules>\n        <module>baobab-apps/baobab-task</module>\n    </modules>\n</project>\n",
        encoding="utf-8",
    )
    (config_dir / "installed-apps.json").write_text(
        json.dumps(
            {
                "version": 1,
                "apps": [
                    {
                        "app_id": "task",
                        "artifact_id": "baobab-task",
                        "enabled": True,
                        "installed": True,
                        "install_order": 10,
                    }
                ],
            },
            indent=2,
        ) + "\n",
        encoding="utf-8",
    )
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


def create_app_module(workspace: Workspace, app_id: str, artifact_id: str) -> Path:
    app_dir = workspace.apps_dir / artifact_id / "src" / "main" / "resources"
    app_dir.mkdir(parents=True, exist_ok=True)
    (app_dir / "baobab-app.json").write_text(
        json.dumps(
            {
                "app_id": app_id,
                "app_name": artifact_id,
                "app_label": "Task",
                "package_name": "com.baobab.task",
                "artifact_id": artifact_id,
                "version": "0.1.0",
                "author": "Ada Lovelace",
            },
            indent=2,
        ) + "\n",
        encoding="utf-8",
    )
    return app_dir.parents[2]
