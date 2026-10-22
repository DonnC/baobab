import json
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch
from baobab_cli.services.postgres_testing import OwnedPostgres


class OwnedPostgresTest(unittest.TestCase):
    def test_refuses_cleanup_of_a_container_without_the_run_ownership_label(self):
        with tempfile.TemporaryDirectory() as directory:
            owned = OwnedPostgres("123", Path(directory))
            owned.container_id = "a" * 64
            with patch.object(owned, "command", return_value="some-other-run") as command:
                with self.assertRaisesRegex(ValueError, "ownership"):
                    owned.stop()
                self.assertFalse(any("rm" in call.args[0] for call in command.call_args_list))

    def test_starts_unique_database_and_writes_only_nonsecret_ownership_information(self):
        with tempfile.TemporaryDirectory() as directory:
            owned = OwnedPostgres("123", Path(directory))
            def fake(args, **kwargs):
                if args[0] == "run": return "a" * 64
                if args[0] == "port": return "127.0.0.1:32123"
                if args[0] == "inspect" and "baobab.test.run-id" in str(args): return "123"
                if args[0] == "inspect": return "image-digest"
                if "--version" in args: return "postgres (PostgreSQL) 16"
                return ""
            with patch.object(owned, "command", side_effect=fake) as command:
                settings = owned.start()
                self.assertEqual(settings["baobab.datasource.url"], "jdbc:postgresql://127.0.0.1:32123/baobab_load_123")
                self.assertNotIn(owned.password, (Path(directory) / "postgres.json").read_text())
                owned.stop()
                self.assertTrue(any(call.args[0][0] == "rm" for call in command.call_args_list))
