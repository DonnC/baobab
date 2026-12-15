"""Managed loopback-only development stack. Never adopt or kill unrelated processes."""
from __future__ import annotations

import json
import re
import os
from pathlib import Path
import signal
import socket
import subprocess
import time
from urllib.error import URLError
from urllib.request import urlopen

from baobab_cli.services.engine_runtime import is_process_running, start_engine, stop_engine, wait_for_exit
from baobab_cli.services.installed_apps_state import load_installed_apps_state, loaded_apps
from baobab_cli.services.local_setup import run_local_setup
from baobab_cli.services.maven import build_modules
from baobab_cli.services.prerequisites import resolve_node
from baobab_cli.services.workspace import Workspace

ENGINE_URL = "http://127.0.0.1:8080/actuator/health/readiness"
DESK_URL = "http://127.0.0.1:4200"


def load_state(workspace: Workspace, name: str) -> dict | None:
    path = workspace.state_dir / f"{name}.json"
    if not path.exists():
        return None
    try:
        state = json.loads(path.read_text(encoding="utf-8"))
        pid = state["pid"]
        if not isinstance(pid, int) or pid <= 0:
            raise ValueError("invalid PID")
        if not is_process_running(pid):
            path.unlink()
            return None
        return state
    except (KeyError, json.JSONDecodeError, TypeError) as error:
        raise ValueError(f"Invalid process state at {path}; inspect it before restarting.") from error


def process_cwd(pid: int) -> Path | None:
    """The working directory of a process, or None when it cannot be read."""
    try:
        return Path(os.readlink(f"/proc/{pid}/cwd"))
    except OSError:
        pass
    result = subprocess.run(["lsof", "-a", "-p", str(pid), "-d", "cwd", "-Fn"], capture_output=True, text=True,
                            encoding="utf-8", errors="replace", check=False)
    for line in result.stdout.splitlines():
        if line.startswith("n"):
            return Path(line[1:])
    return None


def assert_owned(state: dict, marker: str, *, title: str | None = None, cwd: Path | None = None) -> None:
    """Refuses unless the PID is still the tracked process. Some tools rename their process (Angular shows
    `ng serve ... (project)`); then the title plus the working directory identify it instead."""
    pid = state["pid"]
    if os.name == "nt":
        result = subprocess.run(
            ["powershell.exe", "-NoProfile", "-Command",
             f"(Get-CimInstance Win32_Process -Filter 'ProcessId = {pid}').CommandLine"],
            capture_output=True, text=True, encoding="utf-8", errors="replace", check=False,
        )
        command = result.stdout if result.returncode == 0 else ""
    else:
        try:
            command = Path(f"/proc/{pid}/cmdline").read_bytes().decode(errors="replace").replace("\0", " ")
        except OSError:
            # macOS has no /proc.
            result = subprocess.run(["ps", "-p", str(pid), "-o", "command="], capture_output=True, text=True, encoding="utf-8", errors="replace", check=False)
            command = result.stdout if result.returncode == 0 else ""
    if marker.casefold() in command.casefold():
        return
    if title and cwd and title in command and os.name != "nt":
        actual = process_cwd(pid)
        if actual is not None and actual.resolve() == cwd.resolve():
            return
    raise ValueError(f"PID {pid} no longer matches the tracked Baobab process. Refusing to adopt or terminate it.")


def port_in_use(port: int) -> bool:
    """Whether something accepts connections on the port. A port a stopped server left in TIME_WAIT does not count:
    the server can bind it again, and on macOS it lingers for up to a minute."""
    with socket.socket() as probe:
        probe.settimeout(1)
        return probe.connect_ex(("127.0.0.1", port)) == 0


def assert_port_free(port: int, wait: float = 5) -> None:
    deadline = time.monotonic() + wait
    while port_in_use(port):
        if time.monotonic() >= deadline:
            raise ValueError(f"Port {port} is occupied. Stop its owner; Baobab will not kill an untracked process.")
        time.sleep(0.5)


ANSI = re.compile(r"\x1b\[[0-9;]*m")


FAILED_START = ("APPLICATION FAILED TO START", "Application run failed")


def _log_since(log_path: Path, offset: int, limit: int = 400_000) -> str:
    """What the server wrote after `offset`: the log is appended to across starts."""
    try:
        with log_path.open("rb") as log:
            log.seek(0, 2)
            end = log.tell()
            log.seek(max(offset if offset <= end else 0, end - limit))
            return log.read().decode("utf-8", errors="replace")
    except OSError:
        return ""


def log_size(log_path: Path) -> int:
    try:
        return log_path.stat().st_size
    except OSError:
        return 0


def startup_failed(log_path: Path, since: int = 0) -> bool:
    tail = _log_since(log_path, since)
    return any(marker in tail for marker in FAILED_START)


def startup_cause(log_path: Path, since: int = 0) -> str:
    """The deepest `Caused by:` the server logged in this start, which usually names what to fix."""
    lines = _log_since(log_path, since).splitlines()[-600:]
    if not lines:
        return ""
    causes = [ANSI.sub("", line).strip() for line in lines if ANSI.sub("", line).lstrip().startswith("Caused by:")]
    if not causes:
        return ""
    cause = causes[-1].removeprefix("Caused by:").strip()
    return " " + cause.split(": ", 1)[-1] if ": " in cause else " " + cause


def wait_until_ready(url: str, log_path: Path, *, timeout: float = 120, interval: float = 0.5, health: bool = False,
                     pid: int | None = None, since: int | None = None) -> None:
    """`since` is the log size when this start began; earlier starts' failures in the same log do not count."""
    deadline = time.monotonic() + timeout
    since = log_size(log_path) if since is None else since
    while time.monotonic() < deadline:
        if pid is not None and not is_process_running(pid):
            raise ValueError(f"Baobab stopped during startup.{startup_cause(log_path, since)} Full log: {log_path}")
        if health and startup_failed(log_path, since):
            # A failed Spring start does not always end the process; do not wait out the full timeout.
            raise ValueError(f"Baobab failed to start.{startup_cause(log_path, since)} Full log: {log_path}")
        try:
            with urlopen(url, timeout=min(2, max(0.01, deadline - time.monotonic()))) as response:
                if response.status == 200 and (not health or json.loads(response.read()).get("status") == "UP"):
                    return
        except (URLError, OSError, ValueError):
            pass
        time.sleep(interval)
    raise ValueError(f"{url} did not become ready within {timeout:g}s.{startup_cause(log_path, since)} Full log: {log_path}")


def start_desk(workspace: Workspace, *, port: int = 4200, proxy_config: Path | None = None) -> dict:
    client = workspace.root / "desk"
    entry = client / "node_modules" / "@angular" / "cli" / "bin" / "ng.js"
    if not entry.exists():
        raise ValueError("Angular CLI is missing. Run `baobab setup` first.")
    log = workspace.config_dir / "logs" / "desk.out.log"
    log.parent.mkdir(parents=True, exist_ok=True)
    command = [resolve_node(), str(entry), "serve", "--host", "127.0.0.1", "--port", str(port)]
    if proxy_config is not None:
        command.extend(["--proxy-config", str(proxy_config.resolve())])
    environment = dict(os.environ, NG_CLI_ANALYTICS="false")
    with log.open("ab") as output:
        process = subprocess.Popen(command, cwd=client, stdout=output, stderr=subprocess.STDOUT,
                                   env=environment, shell=False, start_new_session=os.name != "nt",
                                   creationflags=(subprocess.CREATE_NEW_PROCESS_GROUP | subprocess.CREATE_NO_WINDOW) if os.name == "nt" else 0)
    state = {"pid": process.pid, "command": " ".join(command), "entry": str(entry), "log_path": str(log)}
    (workspace.state_dir / "desk.json").write_text(json.dumps(state, indent=2) + "\n", encoding="utf-8")
    return state


def stop_desk(workspace: Workspace, state: dict) -> None:
    assert_owned(state, str(workspace.root / "desk" / "node_modules" / "@angular" / "cli" / "bin" / "ng.js"),
                     title="ng serve", cwd=workspace.root / "desk")
    pid = state["pid"]
    if os.name == "nt":
        subprocess.run(["taskkill", "/PID", str(pid), "/T", "/F"], capture_output=True, check=False)
    else:
        os.kill(pid, signal.SIGTERM)
    wait_for_exit(pid)
    if is_process_running(pid):
        raise ValueError(f"Desk PID {pid} did not stop; state retained.")
    (workspace.state_dir / "desk.json").unlink(missing_ok=True)


def build_new_apps(workspace: Workspace) -> None:
    """Compile apps that were never built, such as one just made by `app create`; the server loads only compiled classes."""
    modules = [f"baobab-apps/{app.artifact_id}" for app in load_installed_apps_state(workspace).apps
               if app.installed and app.enabled
               and (workspace.apps_dir / app.artifact_id / "pom.xml").is_file()
               and not (workspace.apps_dir / app.artifact_id / "target/classes").is_dir()]
    if modules:
        print(f"Building {', '.join(modules)} (tests skipped)...", flush=True)
        build_modules(workspace, modules, skip_tests=True)


def start_local(workspace: Workspace, *, no_setup: bool = False, skip_tests: bool = False, timeout: float = 300) -> None:
    engine = load_state(workspace, "engine")
    desk = load_state(workspace, "desk")
    if engine:
        assert_owned(engine, str(workspace.server_dir / "target"))
        if "--spring.profiles.active=local" not in engine.get("command", ""):
            raise ValueError("The tracked engine is not in local mode. Stop it before launching the local stack.")
    else:
        assert_port_free(8080)
    if desk:
        assert_owned(desk, str(workspace.root / "desk" / "node_modules" / "@angular" / "cli" / "bin" / "ng.js"),
                     title="ng serve", cwd=workspace.root / "desk")
    else:
        assert_port_free(4200)
    if bool(engine) != bool(desk) and not no_setup:
        raise ValueError("Only part of the stack is running. Use down before rebuilding, or up --no-setup to resume.")
    if not engine and not desk and not no_setup:
        run_local_setup(workspace, skip_tests=skip_tests)
        assert_port_free(8080)
        assert_port_free(4200)
    if not engine:
        build_new_apps(workspace)
    elif "apps" in engine and engine["apps"] != loaded_apps(workspace):
        # Build first: when that fails, the backend that is running stays up.
        build_new_apps(workspace)
        print("Installed apps changed; restarting the local backend...", flush=True)
        stop_engine(workspace, engine["pid"])
        assert_port_free(8080)
        engine = None
    new_engine = None
    new_desk = None
    try:
        engine_log = workspace.config_dir / "logs" / "engine.out.log"
        since = log_size(engine_log)
        if not engine:
            print("Starting local backend...", flush=True)
            new_engine = start_engine(workspace, profile="local")
        engine_log = new_engine.log_path if new_engine else Path(engine["log_path"])
        wait_until_ready(ENGINE_URL, engine_log, timeout=timeout, health=True, pid=new_engine.pid if new_engine else engine["pid"],
                         since=since if new_engine else 0)
        if not desk:
            print("Starting local desk...", flush=True)
            new_desk = start_desk(workspace)
        wait_until_ready(DESK_URL, Path((new_desk or desk)["log_path"]), timeout=timeout, pid=(new_desk or desk)["pid"])
    except (Exception, KeyboardInterrupt):
        # Roll back only this launch; preserve previously running services. A rollback problem must never hide
        # why the launch failed, so it is reported after the original error rather than instead of it.
        try:
            if new_desk:
                stop_desk(workspace, new_desk)
            if new_engine:
                stop_engine(workspace, new_engine.pid, force=True)
        except Exception as rollback:
            print(f"Also: {rollback}", flush=True)
        raise


def stop_local_engine(workspace: Workspace) -> None:
    """Stop only the tracked local backend; Desk keeps running."""
    engine = load_state(workspace, "engine")
    if engine:
        assert_owned(engine, str(workspace.server_dir / "target"))
        stop_engine(workspace, engine["pid"])


def restart_local_engine(workspace: Workspace, *, timeout: float = 300) -> None:
    stop_local_engine(workspace)
    assert_port_free(8080)
    started = start_engine(workspace, profile="local")
    wait_until_ready(ENGINE_URL, started.log_path, timeout=timeout, health=True, pid=started.pid)


def stop_local(workspace: Workspace) -> None:
    desk = load_state(workspace, "desk")
    engine = load_state(workspace, "engine")
    # Validate both identities before stopping either.
    if desk:
        assert_owned(desk, str(workspace.root / "desk" / "node_modules" / "@angular" / "cli" / "bin" / "ng.js"),
                     title="ng serve", cwd=workspace.root / "desk")
    if engine:
        assert_owned(engine, str(workspace.server_dir / "target"))
    if desk:
        stop_desk(workspace, desk)
    if engine:
        stop_engine(workspace, engine["pid"])


def local_status(workspace: Workspace) -> dict:
    result = {}
    for name, url in (("engine", ENGINE_URL), ("desk", DESK_URL)):
        state = load_state(workspace, name)
        ready = False
        if state:
            if name == "engine":
                assert_owned(state, str(workspace.server_dir / "target"))
            else:
                assert_owned(state, str(workspace.root / "desk" / "node_modules" / "@angular" / "cli" / "bin" / "ng.js"),
                             title="ng serve", cwd=workspace.root / "desk")
            try:
                wait_until_ready(url, Path(state["log_path"]), timeout=2, interval=0.1, health=name == "engine")
                ready = True
            except ValueError:
                pass
        result[name] = {"running": state is not None, "ready": ready, "pid": state["pid"] if state else None,
                        "url": url, "log": state.get("log_path") if state else None}
    return result
