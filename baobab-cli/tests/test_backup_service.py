from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
import zipfile

from tests.test_local_setup import build_workspace
from baobab_cli.services.database_config import DatabaseConfig
from baobab_cli.services.backup_service import restore_snapshot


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
