import os
import tempfile
import unittest
from unittest.mock import Mock, patch
from bot.browser import BrowserProvider
from bot import login, inspect
from baobab_rpa import ValidationError


class SeleniumTest(unittest.TestCase):
    def test_browser_selection_mode_binary_and_cleanup(self):
        for kind in ("chrome", "edge", "firefox"):
            with self.subTest(kind=kind), tempfile.TemporaryDirectory() as temp:
                driver = Mock()
                with patch.dict(os.environ, {"BAOBAB_BOT_BROWSER_KIND": kind,
                        "BAOBAB_BOT_HEADLESS": "false", "BAOBAB_BOT_BROWSER": "custom-browser",
                        "BAOBAB_BOT_DRIVER_PATH": "custom-driver"}), \
                        patch("bot.browser.webdriver." + kind.title(), return_value=driver) as factory:
                    provider = BrowserProvider(temp)
                    session = provider.acquire()
                    options = factory.call_args.kwargs["options"]
                    self.assertEqual("custom-browser", options.binary_location)
                    self.assertEqual("custom-driver", factory.call_args.kwargs["service"].path)
                    self.assertFalse(any("headless" in arg for arg in options.arguments))
                    provider.ensure_valid(session)
                    provider.release(session)
                    driver.quit.assert_called_once()

    def test_invalid_kind_and_failed_configuration(self):
        with tempfile.TemporaryDirectory() as temp:
            with patch.dict(os.environ, {"BAOBAB_BOT_BROWSER_KIND": "unknown"}):
                with self.assertRaises(ValidationError): BrowserProvider(temp).acquire()
            driver = Mock()
            driver.set_page_load_timeout.side_effect = RuntimeError("configuration failed")
            with patch.dict(os.environ, {"BAOBAB_BOT_BROWSER_KIND": "chrome"}), \
                    patch("bot.browser.webdriver.Chrome", return_value=driver):
                with self.assertRaises(RuntimeError): BrowserProvider(temp).acquire()
                driver.quit.assert_called_once()

    def test_session_mismatch_is_not_silently_reauthenticated(self):
        ctx = Mock(resource={"sessionId": "new", "driver": Mock()},
                   outputs={"login": {"sessionId": "old"}})
        with self.assertRaises(ValidationError): inspect(ctx)
        ctx.resource["driver"].refresh.assert_not_called()

    @unittest.skipUnless(os.getenv("BAOBAB_LIVE_BROWSER_TEST") == "1", "Explicit public-site opt-in")
    def test_live_login_reload_same_session_and_file_evidence(self):
        with tempfile.TemporaryDirectory() as temp, patch.dict(os.environ, {"BAOBAB_BOT_ARTIFACTS": temp}):
            provider = BrowserProvider(temp)
            session = provider.acquire()
            try:
                ctx = Mock(resource=session, outputs={})
                ctx.attach_file.return_value = {"reference": "test-file"}
                ctx.outputs["login"] = login(ctx)["output"]
                output = inspect(ctx)["output"]
                self.assertTrue(output["sharedSession"])
                path = ctx.attach_file.call_args.args[0]
                self.assertTrue(path.read_bytes().startswith(b"\x89PNG"))
            finally:
                provider.release(session)
