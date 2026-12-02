import io
import json
import unittest
from unittest import mock
from urllib.error import HTTPError, URLError

from typer.testing import CliRunner

from baobab_cli.cli import app


def refused(status, body):
    return HTTPError("http://127.0.0.1:8080/api/automation/runs/r1/data", status, "Conflict", {},
                     io.BytesIO(json.dumps(body).encode()))


class RpaCommandsTest(unittest.TestCase):
    def invoke(self, client, *args, token="token"):
        with mock.patch.dict("os.environ", {"BAOBAB_TOKEN": token or ""}), \
                mock.patch("baobab_cli.commands.rpa.sdk", return_value=(lambda *a: client, None)):
            return CliRunner().invoke(app, ["rpa", *args])

    def test_data_sends_the_revision_and_reports_the_new_one(self):
        client = mock.Mock()
        client.update_data.return_value = {"id": "r1", "state": "PAUSED", "revision": 8}
        result = self.invoke(client, "data", "r1", "--revision", "7", "--data", '{"note": "checked"}')
        self.assertEqual(result.exit_code, 0, result.output)
        client.update_data.assert_called_once_with("r1", 7, {"note": "checked"})
        self.assertEqual(json.loads(result.output)["revision"], 8)

    def test_a_refused_request_shows_the_server_message_without_a_traceback(self):
        client = mock.Mock()
        client.update_data.side_effect = refused(409, {"message": "Run data changed or execution is not at a safe boundary"})
        result = self.invoke(client, "data", "r1", "--revision", "7", "--data", "{}")
        self.assertEqual(result.exit_code, 1)
        self.assertIn("Baobab refused the request (409): Run data changed", result.output)
        self.assertNotIn("Traceback", result.output)

    def test_server_codes_are_shown_with_the_message(self):
        client = mock.Mock()
        client.start.side_effect = refused(400, {"code": "UNKNOWN_WORKFLOW", "message": "Exactly one registered workflow is required"})
        with self.subTest("start"), mock.patch("pathlib.Path.is_file", return_value=True), \
                mock.patch("pathlib.Path.read_text", return_value='{"name": "w", "version": "1"}'):
            result = self.invoke(client, "start", "rpa.json", "--key", "k1")
        self.assertEqual(result.exit_code, 1)
        self.assertIn("(400): UNKNOWN_WORKFLOW: Exactly one registered workflow is required", result.output)

    def test_an_unreachable_server_is_reported_plainly(self):
        client = mock.Mock()
        client.get_run.side_effect = URLError("Connection refused")
        result = self.invoke(client, "status", "r1")
        self.assertEqual(result.exit_code, 1)
        self.assertIn("Cannot reach Baobab: Connection refused", result.output)

    def test_data_must_be_a_json_object(self):
        client = mock.Mock()
        for value in ["not json", "[1, 2]"]:
            with self.subTest(value=value):
                result = self.invoke(client, "data", "r1", "--revision", "1", "--data", value)
                self.assertEqual(result.exit_code, 1)
                self.assertIn("--data must be a JSON object", result.output)
        client.update_data.assert_not_called()

    def test_start_passes_the_document_and_parent_run(self):
        client = mock.Mock()
        client.start.return_value = {"id": "r2"}
        with mock.patch("pathlib.Path.is_file", return_value=True), \
                mock.patch("pathlib.Path.read_text", return_value='{"name": "w", "version": "1"}'):
            result = self.invoke(client, "start", "rpa.json", "--key", "k1", "--reference", "Invoice/INV-001", "--parent", "r1")
        self.assertEqual(result.exit_code, 0, result.output)
        client.start.assert_called_once_with("w", "1", "k1", {}, reference=("Invoice", "INV-001"), parent_run="r1")

    def test_start_by_bot_name_uses_the_given_or_latest_version(self):
        client = mock.Mock()
        client.start.return_value = {"id": "r3"}
        for target, version in (("invoice-bot@2", "2"), ("invoice-bot", None)):
            with self.subTest(target=target):
                client.start.reset_mock()
                result = self.invoke(client, "start", target, "--key", "k3")
                self.assertEqual(result.exit_code, 0, result.output)
                client.start.assert_called_once_with("invoice-bot", version, "k3", {}, reference=None, parent_run=None)

    def test_bots_are_found_by_search_and_document(self):
        client = mock.Mock()
        client.bots.return_value = [{"name": "invoice-bot", "version": "2", "app": "finance", "runtime": "in_app", "documents": ["Invoice"]}]
        result = self.invoke(client, "bots", "--search", "invoice", "--document", "Invoice")
        self.assertEqual(result.exit_code, 0, result.output)
        client.bots.assert_called_once_with(search="invoice", document="Invoice")
        self.assertEqual(json.loads(result.output)[0]["app"], "finance")

    def test_a_reference_needs_a_type_and_a_name(self):
        client = mock.Mock()
        for value in ["Invoice", "/INV-001", "Invoice/"]:
            with self.subTest(value=value):
                result = self.invoke(client, "list", "--reference", value)
                self.assertEqual(result.exit_code, 1)
                self.assertIn("--reference must be DocumentType/name", result.output)
        client.runs.assert_not_called()

    def test_list_filters_by_document_parent_state_and_bot(self):
        client = mock.Mock()
        client.runs.return_value = [{"id": "r1"}]
        result = self.invoke(client, "list", "--reference", "Invoice/INV-001", "--state", "PAUSED", "--bot", "invoice-bot")
        self.assertEqual(result.exit_code, 0, result.output)
        client.runs.assert_called_once_with(reference=("Invoice", "INV-001"), parent_run=None, state="PAUSED", workflow="invoice-bot", limit=50)

    def test_a_missing_token_is_refused_before_any_request(self):
        client = mock.Mock()
        result = self.invoke(client, "status", "r1", token=None)
        self.assertEqual(result.exit_code, 1)
        self.assertIn("Set BAOBAB_TOKEN to an authorized token", result.output)
        client.get_run.assert_not_called()


if __name__ == "__main__":
    unittest.main()
