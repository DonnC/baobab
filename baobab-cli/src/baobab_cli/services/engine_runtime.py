from __future__ import annotations

import json
import os
import signal
import subprocess
import time
from dataclasses import dataclass
from pathlib import Path

from baobab_cli.services.java_runtime import resolve_java, workspace_java_args
from baobab_cli.services.maven import server_jar_path
from baobab_cli.services.workspace import Workspace


@dataclass(frozen=True)
class EngineLaunchResult:
    pid: int
    command: str
    jar_path: Path
    log_path: Path


def state_file(workspace: Workspace) -> Path:
    return workspace.state_dir / "engine.json"


def write_engine_state(
    workspace: Workspace,
    *,
    pid: int,
    command: str,
    jar_path: Path,
    log_path: Path,
    apps: list[list] | None = None,
) -> None:
    payload = {
        "pid": pid,
        "command": command,
        "jar_path": str(jar_path),
        "log_path": str(log_path),
    }
    if apps is not None:
        payload["apps"] = apps
    state_file(workspace).write_text(json.dumps(payload, indent=2) + "\n", encoding="utf-8")


def clear_engine_state(workspace: Workspace) -> None:
    state_file(workspace).unlink(missing_ok=True)


def start_engine(workspace: Workspace, *, profile: str | None = None) -> EngineLaunchResult:
    jar_path = server_jar_path(workspace.server_dir)
    log_path = workspace.config_dir / "logs" / "engine.out.log"
    log_path.parent.mkdir(parents=True, exist_ok=True)
    java = resolve_java()
    from baobab_cli.services.app_classpath import server_launch_arguments
    from baobab_cli.services.installed_apps_state import loaded_apps
    apps = loaded_apps(workspace)
    command = [
        java,
        *workspace_java_args(workspace.root),
        f"-Dbaobab.bootstrap.workspaceRoot={workspace.root}",
        *server_launch_arguments(workspace, jar_path),
    ]
    if profile:
        command.append(f"--spring.profiles.active={profile}")

    with log_path.open("ab") as output:
        process = subprocess.Popen(
            command,
            cwd=workspace.root,
            stdout=output,
            stderr=subprocess.STDOUT,
            shell=False,
            creationflags=(subprocess.CREATE_NEW_PROCESS_GROUP | subprocess.CREATE_NO_WINDOW) if os.name == "nt" else 0,
            start_new_session=os.name != "nt",
        )

    result = EngineLaunchResult(
        pid=process.pid,
        command=" ".join(command),
        jar_path=jar_path,
        log_path=log_path,
    )
    write_engine_state(
        workspace,
        pid=result.pid,
        command=result.command,
        jar_path=result.jar_path,
        log_path=result.log_path,
        apps=apps,
    )
    return result


def stop_engine(workspace: Workspace, pid: int | None, force: bool = False) -> bool:
    if pid is None:
        clear_engine_state(workspace)
        return False
    if not is_process_running(pid):
        clear_engine_state(workspace)
        return False

    if os.name == "nt":
        subprocess.run(
            ["taskkill", "/PID", str(pid), "/T", "/F"],
            capture_output=True,
            text=True, encoding="utf-8", errors="replace",
            check=False,
            shell=False,
        )
    else:
        os.kill(pid, signal.SIGTERM)
    wait_for_exit(pid)
    if force and is_process_running(pid) and os.name != "nt":
        # Only for a launch this command started and is rolling back.
        os.kill(pid, signal.SIGKILL)
        wait_for_exit(pid, 10)
    if is_process_running(pid):
        raise ValueError(f"Process {pid} did not stop; preserving its state file for inspection.")
    clear_engine_state(workspace)
    return True


def restart_engine(workspace: Workspace, pid: int | None) -> EngineLaunchResult:
    stop_engine(workspace, pid)
    return start_engine(workspace)


def is_process_running(pid: int | None) -> bool:
    if pid is None:
        return False
    if os.name == "nt":
        completed = subprocess.run(
            ["tasklist", "/FI", f"PID eq {pid}"],
            capture_output=True,
            text=True, encoding="utf-8", errors="replace",
            check=False,
            shell=False,
        )
        if completed.returncode != 0:
            raise ValueError('Unable to inspect process state; refusing to treat the tracked engine as stopped.')
        return str(pid) in completed.stdout
    try:
        # Our own child that has exited stays a zombie until reaped, and signal 0 still reaches a zombie.
        if os.waitpid(pid, os.WNOHANG)[0] == pid:
            return False
    except ChildProcessError:
        pass  # Not our child: another command started it.
    try:
        os.kill(pid, 0)
        return True
    except OSError:
        return False


def wait_for_exit(pid: int, timeout_seconds: int = 20) -> None:
    deadline = time.time() + timeout_seconds
    while time.time() < deadline:
        if not is_process_running(pid):
            return
        time.sleep(0.5)
