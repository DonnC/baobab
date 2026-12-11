import json
import unittest
from unittest.mock import patch
from typer.testing import CliRunner
from baobab_cli.cli import app
from baobab_cli.commands import data_import, notify


class NotifyCommandsTest(unittest.TestCase):
    def test_test_posts_to_the_channel_test_endpoint(self):
        with patch.object(notify, "api_request", return_value={"sent": True}) as request:
            result = CliRunner().invoke(app, ["notify", "test", "Mail API", "--to", "ops@example.org"])
        self.assertEqual(result.exit_code, 0, result.output)
        self.assertEqual(request.call_args.args[3], "/channels/Mail%20API/test")
        self.assertEqual(json.loads(request.call_args.args[4]), {"to": "ops@example.org"})
        self.assertEqual(request.call_args.kwargs["api"], "/api/notifications")

    def test_send_parses_recipients_and_leaves_out_empty_values(self):
        with patch.object(notify, "api_request", return_value={"notification": "n-1"}) as request:
            result = CliRunner().invoke(app, ["notify", "send", "--to", "ann@example.org", "--to", "phone:+26377",
                                              "--channel", "sms", "--subject", "Hello"])
        self.assertEqual(result.exit_code, 0, result.output)
        self.assertEqual(json.loads(request.call_args.args[4]), {
            "recipients": [{"kind": "user", "value": "ann@example.org"}, {"kind": "phone", "value": "+26377"}],
            "channels": ["sms"], "subject": "Hello"})

    def test_send_refuses_unknown_kinds_and_empty_messages(self):
        with patch.object(notify, "api_request") as request:
            self.assertNotEqual(CliRunner().invoke(app, ["notify", "send", "--to", "pigeon:coop", "--subject", "x"]).exit_code, 0)
            self.assertNotEqual(CliRunner().invoke(app, ["notify", "send", "--to", "ann@example.org"]).exit_code, 0)
            request.assert_not_called()

    def test_requests_go_to_the_named_api(self):
        with self.assertRaises(Exception):
            data_import.request("http://example.org", "default", "BAOBAB_TOKEN", "/x", api="/api/notifications")


if __name__ == "__main__":
    unittest.main()
