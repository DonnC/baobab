import json
import os
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
from typer.testing import CliRunner
from baobab_cli.cli import app
from baobab_cli.commands import data_import


class ImportCommandsTest(unittest.TestCase):
    def test_check_sends_mapping_and_explicit_clears(self):
        with tempfile.TemporaryDirectory() as directory:
            mapping = Path(directory) / "mapping.json"
            mapping.write_text('{"Record":"_target","Notes":"description"}')
            with patch.object(data_import, "request", return_value={"state": "Checking"}) as request:
                result = CliRunner().invoke(app, ["import", "check", "run-1", "--mapping", str(mapping), "--clear", "description"])
            self.assertEqual(result.exit_code, 0, result.output)
            self.assertEqual(json.loads(request.call_args.args[4]), {"mapping": {"Record": "_target", "Notes": "description"}, "clear": ["description"]})

    def test_start_and_rows_use_same_import_api(self):
        with patch.object(data_import, "request", return_value={"state": "Running"}) as request:
            result = CliRunner().invoke(app, ["import", "start", "run-1"])
            self.assertEqual(result.exit_code, 0, result.output)
            self.assertEqual(request.call_args.args[3:5], ("/run-1/start", b"{}"))
            result = CliRunner().invoke(app, ["import", "rows", "run-1", "--offset", "50"])
            self.assertEqual(result.exit_code, 0, result.output)
            self.assertEqual(request.call_args.args[3], "/run-1/rows?offset=50")

    def test_request_rejects_credentials_or_insecure_remote_addresses(self):
        for url in ["http://example.org", "https://user:secret@example.org", "https://example.org?token=secret"]:
            with self.assertRaises(Exception):
                data_import.request(url, "default", "BAOBAB_TOKEN", "/run-1")

    def test_upload_uses_multipart_and_limits_size_before_reading(self):
        with tempfile.TemporaryDirectory() as directory:
            file = Path(directory) / "projects.csv"
            file.write_text("project_name,start_date\nExample,2026-12-06\n")
            with patch.object(data_import, "request", return_value={"id": "run-1"}) as request:
                result = CliRunner().invoke(app, ["import", "upload", "Project", str(file)])
            self.assertEqual(result.exit_code, 0, result.output)
            payload = request.call_args.args[4]
            self.assertIn(b'filename="projects.csv"', payload)
            self.assertIn(b'Example,2026-12-06', payload)
            file.write_bytes(b"x" * (5 * 1024 * 1024 + 1))
            with patch.object(data_import, "request") as request:
                result = CliRunner().invoke(app, ["import", "upload", "Project", str(file)])
                self.assertNotEqual(result.exit_code, 0)
                request.assert_not_called()

    def test_download_refuses_to_overwrite_existing_file(self):
        with tempfile.TemporaryDirectory() as directory:
            file = Path(directory) / "template.csv"
            file.write_text("keep")
            with patch.object(data_import, "request") as request:
                result = CliRunner().invoke(app, ["import", "template", "Task", "--output", str(file)])
            self.assertNotEqual(result.exit_code, 0)
            self.assertEqual(file.read_text(), "keep")
            request.assert_not_called()
