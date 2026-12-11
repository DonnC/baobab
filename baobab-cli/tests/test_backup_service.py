from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
import zipfile

from tests.test_local_setup import build_workspace
from baobab_cli.services.database_config import DatabaseConfig
from baobab_cli.services.backup_service import postgres_reset_script, restore_snapshot


class BackupSafetyTest(unittest.TestCase):
    def test_jdbc_postgres_url_fields(self):
        config = DatabaseConfig("jdbc:postgresql://db.example:5544/operations", "operator", "secret")
        self.assertEqual("db.example", config.host)
        self.assertEqual(5544, config.port)
        self.assertEqual("operations", config.database_name)

    def test_postgres_restore_is_fail_fast_and_uses_configured_username(self):
        with tempfile.TemporaryDirectory() as directory:
            workspace = build_workspace(Path(directory))
            archive = workspace.backups_dir / "snapshot.zip"
            with zipfile.ZipFile(archive, "w") as output:
                output.writestr("snapshot.sql", "SELECT 1;")
            config = DatabaseConfig("jdbc:postgresql://localhost/operations", "operator", "secret")
            with patch("baobab_cli.services.backup_service.resolve_psql", return_value="psql"), \
                 patch("baobab_cli.services.backup_service.run_psql") as restore:
                restore_snapshot(workspace, config, archive)
                command = restore.call_args.args[0]
                self.assertIn("--username=operator", command)
                self.assertIn("--set=ON_ERROR_STOP=1", command)
                self.assertIn("--single-transaction", command)

    def test_postgres_restore_replaces_the_public_schema_in_the_same_transaction(self):
        with tempfile.TemporaryDirectory() as directory:
            workspace = build_workspace(Path(directory))
            archive = workspace.backups_dir / "snapshot.zip"
            with zipfile.ZipFile(archive, "w") as output:
                output.writestr("snapshot.sql", "CREATE TABLE a (id int);")
            config = DatabaseConfig("jdbc:postgresql://localhost/operations", "operator", "secret")
            scripts = []

            def capture(command, password):
                scripts.append(Path(command[command.index("--file") + 1]).read_text(encoding="utf-8"))

            with patch("baobab_cli.services.backup_service.resolve_psql", return_value="psql"), \
                 patch("baobab_cli.services.backup_service.run_psql", side_effect=capture):
                restore_snapshot(workspace, config, archive)
            lines = scripts[0].splitlines()
            self.assertEqual("DROP SCHEMA IF EXISTS public CASCADE;", lines[0])
            self.assertEqual("CREATE SCHEMA public;", lines[1])
            self.assertTrue(lines[2].startswith("\\i ") and lines[2].endswith("snapshot.sql'"))

    def test_postgres_reset_leaves_schema_creation_to_a_dump_that_has_it(self):
        with tempfile.TemporaryDirectory() as directory:
            dump = Path(directory) / "dump.sql"
            dump.write_text("SET x = 1;\nCREATE SCHEMA public;\n", encoding="utf-8")
            self.assertNotIn("CREATE SCHEMA public;", postgres_reset_script(dump).splitlines()[1])

    def test_h2_restore_loads_a_new_file_and_swaps_it_in(self):
        with tempfile.TemporaryDirectory() as directory:
            workspace = build_workspace(Path(directory))
            live = workspace.root / "baobabDb.mv.db"
            live.write_text("old", encoding="utf-8")
            (workspace.root / "baobabDb.trace.db").write_text("trace", encoding="utf-8")
            archive = workspace.backups_dir / "snapshot.zip"
            with zipfile.ZipFile(archive, "w") as output:
                output.writestr("snapshot.sql", "CREATE TABLE a (id int);")
            config = DatabaseConfig("jdbc:h2:file:./baobabDb;MODE=PostgreSQL", "sa", "")
            urls = []

            def load(staged, script):
                urls.append(staged.url)
                base = staged.url.removeprefix("jdbc:h2:file:").split(";", 1)[0]
                Path(base + ".mv.db").write_text("new", encoding="utf-8")

            with patch("baobab_cli.services.backup_service.restore_h2_database", side_effect=load):
                restore_snapshot(workspace, config, archive)
            self.assertNotIn("./baobabDb;", urls[0])
            self.assertTrue(urls[0].endswith(";MODE=PostgreSQL"))
            self.assertEqual("new", live.read_text(encoding="utf-8"))
            self.assertFalse((workspace.root / "baobabDb.trace.db").exists())

    def test_failed_h2_load_keeps_the_current_database(self):
        with tempfile.TemporaryDirectory() as directory:
            workspace = build_workspace(Path(directory))
            live = workspace.root / "baobabDb.mv.db"
            live.write_text("old", encoding="utf-8")
            archive = workspace.backups_dir / "snapshot.zip"
            with zipfile.ZipFile(archive, "w") as output:
                output.writestr("snapshot.sql", "broken")
            config = DatabaseConfig("jdbc:h2:file:./baobabDb", "sa", "")
            with patch("baobab_cli.services.backup_service.restore_h2_database",
                       side_effect=ValueError("H2 restore failed.")):
                with self.assertRaises(ValueError):
                    restore_snapshot(workspace, config, archive)
            self.assertEqual("old", live.read_text(encoding="utf-8"))


class RestoreCommandTest(unittest.TestCase):
    def test_restore_refuses_while_baobab_runs(self):
        from typer.testing import CliRunner
        from baobab_cli.commands.backup import app
        with tempfile.TemporaryDirectory() as directory:
            workspace = build_workspace(Path(directory))
            with patch("baobab_cli.commands.backup.resolve_workspace", return_value=workspace), \
                 patch("baobab_cli.services.local_runtime.load_state", return_value={"pid": 1}), \
                 patch("baobab_cli.commands.backup.restore_snapshot") as restore:
                result = CliRunner().invoke(app, ["restore", str(workspace.backups_dir / "x.zip")])
            self.assertNotEqual(0, result.exit_code)
            self.assertIn("Stop Baobab first", result.output)
            restore.assert_not_called()

    def test_restore_backs_up_current_data_first(self):
        from typer.testing import CliRunner
        from baobab_cli.commands.backup import app
        with tempfile.TemporaryDirectory() as directory:
            workspace = build_workspace(Path(directory))
            (workspace.root / "baobabDb.mv.db").write_text("live", encoding="utf-8")
            calls = []
            config = DatabaseConfig("jdbc:h2:file:./baobabDb", "sa", "")
            with patch("baobab_cli.commands.backup.resolve_workspace", return_value=workspace), \
                 patch("baobab_cli.services.local_runtime.load_state", return_value=None), \
                 patch("baobab_cli.commands.backup.build_database_config", return_value=config), \
                 patch("baobab_cli.commands.backup.backup_snapshot",
                       side_effect=lambda *a, **k: calls.append("backup") or type("R", (), {"output_file": "kept.zip"})()), \
                 patch("baobab_cli.commands.backup.restore_snapshot",
                       side_effect=lambda *a, **k: calls.append("restore") or type("R", (), {"input_file": "x", "restored_files": []})()):
                result = CliRunner().invoke(app, ["restore", "x.zip"])
            self.assertEqual(0, result.exit_code, result.output)
            self.assertEqual(["backup", "restore"], calls)
