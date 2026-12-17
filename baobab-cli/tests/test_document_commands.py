import json
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch
from urllib.error import HTTPError

from typer.testing import CliRunner

from baobab_cli.cli import app
from baobab_cli.commands import document


def record(**fields):
    return {"vant_schema": {"name": "Task", "sections": []},
            "extracted_schema": {"fields": [{"fieldname": name, "fieldtype": kind} for name, kind in fields.items()]}}


class DocumentCommandsTest(unittest.TestCase):
    def setUp(self):
        self.folder = tempfile.TemporaryDirectory()
        self.addCleanup(self.folder.cleanup)
        self.file = Path(self.folder.name) / "Task.document.json"
        self.file.write_text(json.dumps({"name": "Task", "module": "task", "sections": []}), encoding="utf-8")

    def run_with(self, answers, *arguments):
        with patch.object(document, "api_request", side_effect=answers) as request:
            return CliRunner().invoke(app, ["document", *arguments]), request

    def test_apply_saves_and_says_what_changed(self):
        result, request = self.run_with([record(subject="Data", old="Data", due="Data"), record(subject="Data", due="Date", owner_team="Link")],
                                        "apply", str(self.file))
        self.assertEqual(result.exit_code, 0, result.output)
        self.assertEqual(result.output.splitlines(), ["Task saved.", "  Adds: owner_team", "  Removes: old", "  Changes: due"])
        self.assertEqual(request.call_args.args[3], "/Task/authoring")
        self.assertEqual(request.call_args.kwargs, {"api": "/api/core/document", "method": "PUT"})
        self.assertEqual(json.loads(request.call_args.args[4]), {"vant_schema": {"name": "Task", "module": "task", "sections": []}})

    def test_check_saves_nothing_and_knows_a_new_document(self):
        result, request = self.run_with([HTTPError("", 404, "", {}, None), [{"appId": "task"}], record(subject="Data")], "apply", str(self.file), "--check")
        self.assertEqual(result.exit_code, 0, result.output)
        self.assertIn("Task can be saved as a new document.", result.output)
        self.assertEqual(request.call_args.args[3], "/Task/authoring?check=true")

    def test_a_new_document_needs_an_installed_app(self):
        result, request = self.run_with([HTTPError("", 404, "", {}, None), [{"appId": "stock"}]], "apply", str(self.file))
        self.assertNotEqual(result.exit_code, 0)
        self.assertEqual(request.call_count, 2)

    def test_refuses_files_that_are_not_layouts_without_asking_the_server(self):
        for content in ("{", "[]", '{"sections": []}'):
            self.file.write_text(content, encoding="utf-8")
            result, request = self.run_with([], "apply", str(self.file))
            self.assertNotEqual(result.exit_code, 0)
            request.assert_not_called()

    def test_export_writes_the_layout_and_keeps_existing_files(self):
        target = Path(self.folder.name) / "out.json"
        result, _ = self.run_with([record()], "export", "Task", "--output", str(target))
        self.assertEqual(result.exit_code, 0, result.output)
        self.assertEqual(json.loads(target.read_text(encoding="utf-8"))["name"], "Task")
        result, request = self.run_with([], "export", "Task", "--output", str(target))
        self.assertNotEqual(result.exit_code, 0)
        request.assert_not_called()

    def test_drift_lists_differences_and_fails_only_when_something_needs_doing(self):
        kept = {"document": "Task", "table": "tabTask", "field": "__del_1_old", "kind": "KEPT_COLUMN", "detail": "Old data", "needs_action": False}
        waiting = {**kept, "field": "code", "kind": "UNIQUE_WAITING", "detail": "Existing records share a value", "needs_action": True}
        result, request = self.run_with([{"checked": 1, "differences": [kept]}], "drift", "Task")
        self.assertEqual(result.exit_code, 0, result.output)
        self.assertEqual(request.call_args.args[3], "?document=Task")
        self.assertEqual(result.output.splitlines(), ["Task", "  __del_1_old: Old data.", "1 document checked, nothing to look at."])
        result, _ = self.run_with([{"checked": 40, "differences": [waiting, {"table": "tabOld", "kind": "UNUSED_TABLE", "detail": "No document uses this table", "needs_action": True}]}], "drift")
        self.assertEqual(result.exit_code, 1)
        self.assertIn("tabOld\n  No document uses this table.\n40 documents checked, 2 to look at.", result.output)


if __name__ == "__main__":
    unittest.main()
