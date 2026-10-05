from __future__ import annotations

import tempfile
import unittest
from pathlib import Path
from unittest.mock import Mock, patch

from tests.test_local_setup import build_workspace
from baobab_cli.services.local_runtime import start_local, wait_until_ready


class LocalRuntimeTest(unittest.TestCase):
    def test_ready_tracked_stack_is_reused_without_rebuilding(self):
        with tempfile.TemporaryDirectory() as directory:
            workspace = build_workspace(Path(directory))
            engine = {"pid": 123, "command": "java --spring.profiles.active=local", "log_path": "engine.log"}
            desk = {"pid": 456, "log_path": "desk.log"}
            with (
                patch("baobab_cli.services.local_runtime.load_state", side_effect=[engine, desk]),
                patch("baobab_cli.services.local_runtime.assert_owned"),
                patch("baobab_cli.services.local_runtime.wait_until_ready") as ready,
                patch("baobab_cli.services.local_runtime.run_local_setup") as setup,
                patch("baobab_cli.services.local_runtime.start_engine") as start,
                patch("baobab_cli.services.local_runtime.start_desk") as launch,
            ):
                start_local(workspace)
                setup.assert_not_called()
                start.assert_not_called()
                launch.assert_not_called()
                self.assertEqual(ready.call_count, 2)

    def test_exited_process_fails_readiness_immediately(self):
        with patch("baobab_cli.services.local_runtime.is_process_running", return_value=False):
            with self.assertRaisesRegex(ValueError, "exited during startup"):
                wait_until_ready("http://localhost", Path("startup.log"), timeout=300, pid=123)

    def test_health_requires_up_not_just_http_200(self):
        response = Mock(status=200)
        response.read.return_value = b'{"status":"DOWN"}'
        response.__enter__ = Mock(return_value=response)
        response.__exit__ = Mock(return_value=False)
        with patch("baobab_cli.services.local_runtime.urlopen", return_value=response):
            with self.assertRaisesRegex(ValueError, "did not become ready"):
                wait_until_ready("http://localhost/health", Path("missing.log"), timeout=0.01, interval=0, health=True)

    def test_occupied_port_fails_before_setup(self):
        with tempfile.TemporaryDirectory() as directory:
            workspace = build_workspace(Path(directory))
            with (
                patch("baobab_cli.services.local_runtime.load_state", return_value=None),
                patch("baobab_cli.services.local_runtime.assert_port_free", side_effect=ValueError("occupied")),
                patch("baobab_cli.services.local_runtime.run_local_setup") as setup,
            ):
                with self.assertRaisesRegex(ValueError, "occupied"):
                    start_local(workspace)
                setup.assert_not_called()

    def test_readiness_failure_stops_only_engine_launched_by_this_call(self):
        with tempfile.TemporaryDirectory() as directory:
            workspace = build_workspace(Path(directory))
            engine = Mock(pid=123, log_path=workspace.root / "engine.log")
            with (
                patch("baobab_cli.services.local_runtime.load_state", return_value=None),
                patch("baobab_cli.services.local_runtime.assert_port_free"),
                patch("baobab_cli.services.local_runtime.run_local_setup"),
                patch("baobab_cli.services.local_runtime.start_engine", return_value=engine),
                patch("baobab_cli.services.local_runtime.wait_until_ready", side_effect=ValueError("startup failed")),
                patch("baobab_cli.services.local_runtime.stop_engine") as stop,
            ):
                with self.assertRaisesRegex(ValueError, "startup failed"):
                    start_local(workspace)
                stop.assert_called_once_with(workspace, 123)
