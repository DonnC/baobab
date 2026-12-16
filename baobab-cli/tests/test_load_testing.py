import tempfile
import unittest
from pathlib import Path
from types import SimpleNamespace
from uuid import uuid4
from baobab_cli.services.load_testing import isolated_settings, validate_results
from baobab_cli.services.load_testing import run_load_test
from unittest.mock import patch, MagicMock
import json


class LoadTestingTest(unittest.TestCase):
    def test_spawned_users_and_zero_http_failures_do_not_prove_complete_coverage(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            for completed, abandoned in [(400, 0), (500, 1), (500, 0)]:
                (root / "summary.json").write_text(json.dumps({"requests": 1000, "failures": 0,
                    "completed_iterations": 1000, "user_exceptions": 0, "peak_users": 500,
                    "users_completed_iteration": completed, "abandoned_iterations": abandoned}))
                if completed < 500 or abandoned:
                    with self.assertRaises(ValueError): validate_results(root, expected_users=500)
                else:
                    self.assertEqual(validate_results(root, expected_users=500)["users_completed_iteration"], 500)
            (root / "locust.log").write_text("Not all users finished their tasks in 15 seconds. Stopping them...")
            with self.assertRaisesRegex(ValueError, "unfinished"):
                validate_results(root, expected_users=500)
    def test_final_summary_requires_actual_work_and_includes_user_exceptions(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            for iterations, exceptions in [(0, 0), (1, 1), (1, 0)]:
                (root / "summary.json").write_text(json.dumps({"requests": 5, "failures": 0,
                    "completed_iterations": iterations, "user_exceptions": exceptions}))
                if not iterations or exceptions:
                    with self.assertRaises(ValueError):
                        validate_results(root)
                else:
                    self.assertEqual(validate_results(root)["requests"], 5)
    def test_failed_server_is_reported_and_owned_process_is_cleaned_up(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            workspace = SimpleNamespace(config_dir=root / ".baobab", root=root, server_dir=root / "server")
            (root / "server/src/test/resources/test-workspace").mkdir(parents=True)
            process = MagicMock(pid=1234)
            process.poll.return_value = 2
            with patch("baobab_cli.services.load_testing.ensure_locust"), \
                    patch("baobab_cli.services.load_testing.importlib.metadata.version", return_value="2.46.6"), \
                    patch("baobab_cli.services.load_testing.server_jar_path", return_value=root / "server.jar"), \
                    patch("baobab_cli.services.load_testing.resolve_java", return_value="java"), \
                    patch("baobab_cli.services.load_testing.workspace_java_args", return_value=[]), \
                    patch("baobab_cli.services.load_testing.platform.platform", return_value="isolated-test-platform"), \
                    patch("baobab_cli.services.load_testing.subprocess.Popen", return_value=process), \
                    patch("baobab_cli.services.load_testing.stop_owned_process") as stop:
                with self.assertRaisesRegex(ValueError, "exited before readiness"):
                    run_load_test(workspace, users=1, spawn_rate=1, duration=5,
                                  scenario="mixed", build=False, timeout=1)
                stop.assert_called_once_with(process)
                manifest = json.loads(next((root / ".baobab/test-runs").glob("*/run.json")).read_text())
                self.assertEqual(manifest["status"], "failed")
                self.assertEqual(manifest["server_pid"], 1234)
                self.assertTrue(manifest["server_stopped"])
                report = next((root / ".baobab/test-runs").glob("*/benchmark.md")).read_text()
                self.assertIn("failed", report)
                self.assertTrue((root / ".baobab/test-runs/comparison.md").is_file())

    def test_bad_parameters_fail_before_installation_or_startup(self):
        with patch("baobab_cli.services.load_testing.ensure_locust") as install:
            for scenario, users, spawn_rate, duration in [("unknown", 1, 1, 5), ("read", 0, 1, 5), ("read", 10, 1, 5)]:
                with self.assertRaises(ValueError):
                    run_load_test(None, users=users, spawn_rate=spawn_rate, duration=duration,
                                  scenario=scenario, build=False, timeout=1)
            install.assert_not_called()
    def test_database_is_never_the_workspace_database(self):
        workspace = SimpleNamespace(config_dir=Path(".baobab"))
        first, settings = isolated_settings(workspace, str(uuid4()), 32123)
        second, other = isolated_settings(workspace, str(uuid4()), 32124)
        self.assertNotEqual(first, second)
        self.assertNotEqual(settings["baobab.datasource.url"], other["baobab.datasource.url"])
        self.assertTrue(settings["baobab.datasource.url"].startswith("jdbc:h2:mem:baobab_load_"))
        self.assertEqual(settings["baobab.security.development-actor-auth-enabled"], "false")
        self.assertEqual(Path(settings["baobab.files.root-path"]).parent, first)

    def test_rejects_invalid_run_identifier(self):
        with self.assertRaises(ValueError):
            isolated_settings(SimpleNamespace(config_dir=Path(".baobab")), "../normal-db", 12345)

    def test_no_requests_or_failed_requests_is_not_a_pass(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            for requests, failures in [(0, 0), (3, 1), (3, 0)]:
                (root / "summary.json").write_text(json.dumps({"requests": requests, "failures": failures,
                    "completed_iterations": 1, "user_exceptions": 0}))
                if requests == 0 or failures:
                    with self.assertRaises(ValueError):
                        validate_results(root)
                else:
                    self.assertEqual(validate_results(root)["requests"], 3)
