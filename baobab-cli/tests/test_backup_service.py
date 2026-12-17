import base64
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
import zipfile

from tests.test_local_setup import build_workspace
from baobab_cli.services import secret_keys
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


class RestoreIsAllOrNothingTest(unittest.TestCase):
    OLD, NEW = (base64.b64encode(bytes([n]) * 32).decode() for n in (1, 2))

    def restore(self, directory, **failing):
        workspace = build_workspace(Path(directory))
        live = workspace.root / "baobabDb.mv.db"
        live.write_text("old", encoding="utf-8")
        workspace.files_dir.mkdir(parents=True, exist_ok=True)
        (workspace.files_dir / "kept.txt").write_text("old", encoding="utf-8")
        keys = secret_keys.key_dir(workspace.root)
        keys.mkdir(parents=True)
        secret_keys._write(keys / "site.key", self.OLD)
        archive = workspace.backups_dir / "snapshot.zip"
        new_id = secret_keys.key_id(self.NEW)
        with zipfile.ZipFile(archive, "w") as output:
            output.writestr("snapshot.sql", "CREATE TABLE a (id int);")
            output.writestr("snapshot.json", json.dumps({"scope": "baobab-snapshot", "secret_key_id": new_id}))
            output.writestr(".baobab/files/kept.txt", "new")
            output.writestr(".baobab/files/sub/added.txt", "new")
            output.writestr(f"keys/{new_id}.key", self.NEW + "\n")

        def load(staged, script):
            Path(staged.url.removeprefix("jdbc:h2:file:").split(";", 1)[0] + ".mv.db").write_text("new", encoding="utf-8")

        def state():
            files = {path.relative_to(workspace.files_dir).as_posix(): path.read_text() for path in workspace.files_dir.rglob("*") if path.is_file()}
            return live.read_text(), files, {path.name: path.read_text().strip() for path in keys.glob("*.key")}

        before = state()
        with patch("baobab_cli.services.backup_service.restore_h2_database", side_effect=load), \
             patch.dict("os.environ", {"BAOBAB_SECRET_KEY": ""}):
            if failing:
                with patch(failing["step"], side_effect=failing["error"]), self.assertRaises(type(failing["error"])):
                    restore_snapshot(workspace, DatabaseConfig("jdbc:h2:file:./baobabDb", "sa", ""), archive)
            else:
                restore_snapshot(workspace, DatabaseConfig("jdbc:h2:file:./baobabDb", "sa", ""), archive)
        self.assertEqual([archive], [path for path in workspace.backups_dir.iterdir()])
        return before, state()

    def test_a_restore_replaces_database_files_and_keys(self):
        with tempfile.TemporaryDirectory() as directory:
            _, (database, files, keys) = self.restore(directory)
        self.assertEqual("new", database)
        self.assertEqual({"kept.txt": "new", "sub/added.txt": "new"}, files)
        self.assertEqual(self.NEW, keys["site.key"])
        self.assertIn(self.OLD, keys.values())

    def test_a_failure_at_any_step_leaves_everything_as_it_was(self):
        service = "baobab_cli.services.backup_service."
        for step, error in ((service + "load_h2_script", ValueError("bad dump")), (service + "secret_keys.install", OSError("disk full")),
                            (service + "os.replace", OSError("locked")), (service + "os.replace", KeyboardInterrupt())):
            with self.subTest(step=step, error=error), tempfile.TemporaryDirectory() as directory:
                before, after = self.restore(directory, step=step, error=error)
                self.assertEqual(before, after)

    def test_a_failure_halfway_through_the_files_puts_them_back(self):
        import shutil as real
        copied, copy = [], real.copy2

        def fail_on_the_second(source, target, **options):
            if Path(target).name == "added.txt":
                raise OSError("disk full")
            copied.append(target)
            return copy(source, target, **options)

        with tempfile.TemporaryDirectory() as directory:
            with patch("baobab_cli.services.backup_service.shutil.copy2", side_effect=fail_on_the_second):
                before, after = self.restore(directory, step="baobab_cli.services.backup_service.iso_now", error=OSError())
        self.assertTrue(copied)
        self.assertEqual(before, after)

    def test_keys_put_back_after_a_swap(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            secret_keys.key_dir(root).mkdir(parents=True)
            secret_keys._write(secret_keys.key_dir(root) / "site.key", self.OLD)
            with patch.dict("os.environ", {"BAOBAB_SECRET_KEY": ""}):
                put_back = secret_keys.remember(root)
                secret_keys.install(root, {secret_keys.key_id(self.NEW): self.NEW}, secret_keys.key_id(self.NEW))
                self.assertEqual(secret_keys.key_id(self.NEW), secret_keys.current_id(root))
                put_back()
                self.assertEqual({secret_keys.key_id(self.OLD): self.OLD}, secret_keys.keyring(root))
                self.assertEqual(secret_keys.key_id(self.OLD), secret_keys.current_id(root))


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
