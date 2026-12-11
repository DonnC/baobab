import json
import tempfile
import unittest
import zipfile
from pathlib import Path
from types import SimpleNamespace
from unittest import mock

from typer.testing import CliRunner

from baobab_cli.cli import app
from baobab_cli.services import app_purge


def write(path: Path, text: str) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(text, encoding="utf-8")


CHANGELOG = """<databaseChangeLog>
  <changeSet id="task-001" author="dev"><createTable tableName="tabTask"/></changeSet>
  <changeSet id="task-002" author="dev"><createTable tableName="tabRetiredThing"/></changeSet>
</databaseChangeLog>"""


class PlanTest(unittest.TestCase):
    def setUp(self):
        self.folder = Path(tempfile.mkdtemp())
        self.workspace = SimpleNamespace(files_dir=self.folder / "files", config_dir=self.folder / ".baobab")
        write(self.folder / ".baobab" / "installed-apps.json", json.dumps({"version": 1, "apps": [
            {"app_id": "task", "artifact_id": "baobab-task"}, {"app_id": "task-extra", "artifact_id": "baobab-task-extra"}]}))
        self.manifest = {"app_id": "task", "package_name": "com.example.task"}

    def test_a_source_app_plans_its_documents_tables_and_changesets(self):
        module = self.folder / "baobab-task"
        write(module / "src/main/resources/baobab/metadata/Task.bresource.json", json.dumps({"resource_name": "Task", "table_name": "tabTask"}))
        write(module / "src/main/resources/baobab/metadata/SubTaskItem.bresource.json",
              json.dumps({"resource_name": "SubTaskItem", "table_name": "tabSubTaskItem"}))
        write(module / "src/main/resources/db/changelog/updates/001-task.xml", CHANGELOG)
        write(module / "target/classes/baobab/metadata/Stale.bresource.json", json.dumps({"resource_name": "Stale", "table_name": "tabStale"}))
        plan = app_purge.build_plan(self.workspace, module, self.manifest)
        self.assertEqual(sorted(plan["documents"]), ["SubTaskItem", "Task"], "build output is ignored")
        self.assertEqual(sorted(plan["tables"]), ["tabRetiredThing", "tabSubTaskItem", "tabTask"])
        self.assertEqual(plan["changelogs"], [{"file": "001-task.xml", "ids": ["task-001", "task-002"]}])
        self.assertEqual(plan["packageName"], "com.example.task")
        # Other apps are named so their custom fields survive this app's purge.
        self.assertEqual(plan["otherAppIds"], ["task-extra"])

    def test_a_compiled_release_plans_from_its_jar(self):
        module = self.folder / "release"
        module.mkdir()
        with zipfile.ZipFile(module / "app.jar", "w") as jar:
            jar.writestr("baobab/metadata/Task.bresource.json", json.dumps({"resource_name": "Task", "table_name": "tabTask"}))
            jar.writestr("db/changelog/updates/001-task.xml", CHANGELOG)
        plan = app_purge.build_plan(self.workspace, module, self.manifest)
        self.assertEqual(plan["documents"], ["Task"])
        self.assertIn("tabRetiredThing", plan["tables"])

    def test_an_app_without_documents_still_plans_its_id_and_package(self):
        (self.folder / "bot-only").mkdir()
        plan = app_purge.build_plan(self.workspace, self.folder / "bot-only", self.manifest)
        self.assertEqual((plan["documents"], plan["tables"], plan["appId"]), ([], [], "task"))


class UninstallCommandTest(unittest.TestCase):
    def test_uninstall_asks_first_and_names_what_is_removed(self):
        with mock.patch("baobab_cli.commands.app.find_root", return_value=(Path("."), False)), \
                mock.patch("baobab_cli.commands.app._remove_locally") as remove:
            refused = CliRunner().invoke(app, ["app", "uninstall", "task"])
            self.assertNotEqual(refused.exit_code, 0)
            remove.assert_not_called()
            self.assertIn("permanently remove its tables, records, migration history and files", refused.output)
            self.assertIn("A backup is taken first", refused.output)
            self.assertIn("pass --force", refused.output)
            accepted = CliRunner().invoke(app, ["app", "uninstall", "task", "--no-backup", "--force"])
            self.assertEqual(accepted.exit_code, 0, accepted.output)
            remove.assert_called_once_with("task", False, delete_source=False, files=True)

    def test_install_can_skip_the_rehearsal_on_a_server(self):
        installed = mock.Mock(return_value=Path("/backups/app-install-1"))
        with mock.patch("baobab_cli.commands.app.find_root", return_value=(Path("."), True)), \
                mock.patch("baobab_cli.commands.app.operator.runtime", return_value=mock.MagicMock()), \
                mock.patch("baobab_cli.commands.app.workspace_operation"), \
                mock.patch("baobab_cli.services.managed_apps.install_new", installed):
            result = CliRunner().invoke(app, ["app", "install", "task.zip", "--no-rehearsal"])
        self.assertEqual(result.exit_code, 0, result.output)
        self.assertFalse(installed.call_args.kwargs["rehearse"])
        self.assertIn("not rehearsed on a copy", result.output)


if __name__ == "__main__":
    unittest.main()


class EnableInCloneTest(unittest.TestCase):
    def test_enable_in_a_clone_installs_the_app_from_its_folder(self):
        from tests.test_app_install import build_workspace, create_app_module
        from baobab_cli.services.installed_apps_state import load_installed_apps_state, uninstall_installed_app, upsert_installed_app
        with tempfile.TemporaryDirectory() as temp:
            workspace = build_workspace(Path(temp))
            create_app_module(workspace, "loans", "baobab-loans")
            upsert_installed_app(workspace, "loans", "baobab-loans")
            uninstall_installed_app(workspace, "loans")
            with mock.patch("baobab_cli.commands.app.find_root", return_value=(workspace.root, False)), \
                    mock.patch("baobab_cli.commands.app.resolve_workspace", return_value=workspace):
                result = CliRunner().invoke(app, ["app", "enable", "loans", "--no-build"])
                self.assertEqual(result.exit_code, 0, result.output)
                entry = next(a for a in load_installed_apps_state(workspace).apps if a.app_id == "loans")
                self.assertTrue(entry.installed and entry.enabled)
                again = CliRunner().invoke(app, ["app", "enable", "loans", "--no-build"])
                self.assertNotEqual(again.exit_code, 0)
                self.assertIn("already enabled", again.output)
