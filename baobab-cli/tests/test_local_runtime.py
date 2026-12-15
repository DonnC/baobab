from __future__ import annotations

import tempfile
import unittest
from pathlib import Path
from unittest.mock import Mock, patch

from tests.test_local_setup import build_workspace
from baobab_cli.services.installed_apps_state import loaded_apps, upsert_installed_app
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

    def up_with_running_engine(self, workspace, recorded, build_error=None):
        """Runs `up` against a backend that started with `recorded` apps; returns the ordered calls."""
        calls = []
        engine = {"pid": 123, "command": "java --spring.profiles.active=local", "log_path": "engine.log", **recorded}
        module = "baobab_cli.services.local_runtime."

        def build(_, modules, **options):
            calls.append(("build", modules))
            if build_error:
                raise build_error

        def start(*_, **__):
            calls.append(("start",))
            return Mock(pid=9, log_path=Path("engine.log"))

        with (
            patch(module + "load_state", side_effect=[engine, {"pid": 456, "log_path": "desk.log"}]),
            patch(module + "assert_owned"), patch(module + "assert_port_free"), patch(module + "wait_until_ready"),
            patch(module + "run_local_setup"), patch(module + "start_desk"),
            patch(module + "build_modules", side_effect=build),
            patch(module + "stop_engine", side_effect=lambda *_, **__: calls.append(("stop",))),
            patch(module + "start_engine", side_effect=start),
        ):
            try:
                start_local(workspace, no_setup=True)
            except ValueError as error:
                calls.append(("error", str(error)))
        return calls

    def test_up_builds_and_loads_a_new_app_while_running(self):
        with tempfile.TemporaryDirectory() as directory:
            workspace = build_workspace(Path(directory))
            before = loaded_apps(workspace)
            app = workspace.apps_dir / "baobab-expenses"
            app.mkdir(parents=True)
            (app / "pom.xml").write_text("<project/>")
            upsert_installed_app(workspace, "expenses", "baobab-expenses")
            build = ("build", ["baobab-apps/baobab-expenses"])
            self.assertEqual([build, ("stop",), ("start",)], self.up_with_running_engine(workspace, {"apps": before}))
            # A failed build leaves the running backend alone.
            self.assertEqual([build, ("error", "compile error")],
                             self.up_with_running_engine(workspace, {"apps": before}, ValueError("compile error")))
            (app / "target/classes").mkdir(parents=True)
            self.assertEqual([("stop",), ("start",)], self.up_with_running_engine(workspace, {"apps": before}))
            self.assertEqual([], self.up_with_running_engine(workspace, {"apps": loaded_apps(workspace)}))
            # Started by an older CLI: nothing to compare with, so it is reused as before.
            self.assertEqual([], self.up_with_running_engine(workspace, {}))

    def test_exited_process_fails_readiness_immediately(self):
        with patch("baobab_cli.services.local_runtime.is_process_running", return_value=False):
            with self.assertRaisesRegex(ValueError, "stopped during startup"):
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
                stop.assert_called_once_with(workspace, 123, force=True)

class StartupCauseTest(unittest.TestCase):
    def test_the_deepest_cause_in_the_log_is_reported(self):
        import tempfile
        from pathlib import Path
        from baobab_cli.services.local_runtime import startup_cause
        with tempfile.TemporaryDirectory() as folder:
            log = Path(folder) / "engine.out.log"
            log.write_text("starting\n\x1b[31mCaused by: org.example.BeanException: wiring failed\x1b[0m\n"
                           "Caused by: java.lang.IllegalStateException: The code of bot.step@1 changed while 1 unfinished run(s) use it.\n")
            self.assertEqual(startup_cause(log), " The code of bot.step@1 changed while 1 unfinished run(s) use it.")
            self.assertEqual(startup_cause(Path(folder) / "missing.log"), "")



class PortAndStartupTest(unittest.TestCase):
    def test_only_a_listener_makes_a_port_busy(self):
        import socket
        from baobab_cli.services.local_runtime import assert_port_free, port_in_use
        with socket.socket() as server:
            server.bind(("127.0.0.1", 0))
            server.listen()
            port = server.getsockname()[1]
            self.assertTrue(port_in_use(port))
            with self.assertRaisesRegex(ValueError, "occupied"):
                assert_port_free(port, wait=0)
        self.assertFalse(port_in_use(port), "a closed port is free even while the system keeps it in TIME_WAIT")

    def test_a_failed_spring_start_is_seen_without_waiting_for_the_timeout(self):
        import tempfile
        from pathlib import Path
        from baobab_cli.services.local_runtime import startup_failed
        with tempfile.TemporaryDirectory() as folder:
            log = Path(folder) / "engine.out.log"
            log.write_text("Tomcat started\n")
            self.assertFalse(startup_failed(log))
            log.write_text("***************************\nAPPLICATION FAILED TO START\n***************************\n")
            self.assertTrue(startup_failed(log))
            self.assertFalse(startup_failed(log, since=log.stat().st_size), "an earlier start's failure does not count")


@unittest.skipIf(__import__("os").name == "nt", "zombies are a POSIX concern")
class ExitedChildTest(unittest.TestCase):
    def test_an_exited_child_is_not_running_even_before_it_is_reaped(self):
        import subprocess, sys, time
        from baobab_cli.services.engine_runtime import is_process_running
        child = subprocess.Popen([sys.executable, "-c", "pass"])
        time.sleep(0.5)  # Exited, not yet waited for: a zombie.
        self.assertFalse(is_process_running(child.pid))
