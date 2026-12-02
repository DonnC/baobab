"""Local sample process controls. Desk and the verification browser do not own this worker."""
import argparse
import getpass
import json
import os
from pathlib import Path
import signal
import subprocess
import sys
import time

APP = Path(__file__).resolve().parents[1]
STATE = APP / ".demo/worker-process.json"
ENTRY = APP / "tools/run_worker.py"


def command_line(pid):
    if not isinstance(pid, int) or pid <= 0:
        return ""
    if os.name == "nt":
        result = subprocess.run(["powershell.exe", "-NoProfile", "-NonInteractive", "-Command",
            f"(Get-CimInstance Win32_Process -Filter 'ProcessId = {pid}').CommandLine"], capture_output=True, text=True,
            creationflags=subprocess.CREATE_NO_WINDOW)
        if result.returncode:
            raise RuntimeError("Cannot verify worker process ownership")
        return result.stdout.strip()
    try:
        return Path(f"/proc/{pid}/cmdline").read_bytes().decode().replace("\0", " ")
    except FileNotFoundError:
        result = subprocess.run(["ps", "-p", str(pid), "-o", "command="],capture_output=True,text=True)
        return result.stdout.strip() if result.returncode == 0 else ""


def status():
    if not STATE.is_file():
        return {"running": False}
    state = json.loads(STATE.read_text())
    command = command_line(state["pid"]).replace("/", "\\").lower()
    state["running"] = bool(command and str(ENTRY).replace("/", "\\").lower() in command
                            and str(Path(state["python"])).replace("/", "\\").lower() in command)
    return state


def launch_worker(environment=None):
    if status().get("running"):
        raise RuntimeError("Sample worker is already running; use status or stop first")
    env = dict(os.environ if environment is None else environment)
    env.setdefault("BAOBAB_MANAGER_URL", "http://127.0.0.1:8080")
    env.setdefault("BAOBAB_TENANT", "default")
    env.setdefault("BAOBAB_RESULT_SPOOL", str(APP / ".demo/spool"))
    env.setdefault("BAOBAB_BOT_ARTIFACTS", str(APP / ".demo/artifacts"))
    env["PYTHONUNBUFFERED"] = "1"
    STATE.parent.mkdir(parents=True, exist_ok=True, mode=0o700)
    log = STATE.parent / "worker.log"
    with log.open("ab") as output:
        process = subprocess.Popen([sys.executable, str(ENTRY)], cwd=APP, env=env, stdin=subprocess.DEVNULL,
            stdout=output, stderr=subprocess.STDOUT, start_new_session=os.name != "nt",
            creationflags=(subprocess.CREATE_NO_WINDOW | subprocess.CREATE_NEW_PROCESS_GROUP) if os.name == "nt" else 0)
    STATE.write_text(json.dumps(dict(pid=process.pid, python=sys.executable, entry=str(ENTRY), log=str(log)), indent=2))
    return process


def stop_worker(expected_pid=None):
    state = status()
    if not state.get("running"):
        return False
    if expected_pid is not None and state["pid"] != expected_pid:
        raise RuntimeError("Worker ownership changed; refusing to stop it")
    if os.name == "nt":
        subprocess.run(["taskkill", "/PID", str(state["pid"]), "/T", "/F"], check=True, capture_output=True,
                       creationflags=subprocess.CREATE_NO_WINDOW)
    else:
        os.kill(state["pid"], signal.SIGTERM)
    STATE.unlink(missing_ok=True)
    return True


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description="Independent Browser Demo worker: start, status, stop")
    parser.add_argument("action", choices=("start", "status", "stop"))
    action = parser.parse_args().action
    if action == "start":
        env = dict(os.environ)
        if not env.get("BAOBAB_TOKEN"):
            env["BAOBAB_BOT_USERNAME"] = env.get("BAOBAB_BOT_USERNAME") or input("Baobab username: ")
            env["BAOBAB_BOT_PASSWORD"] = env.get("BAOBAB_BOT_PASSWORD") or getpass.getpass("Baobab password: ")
        process = launch_worker(env)
        time.sleep(1)
        if process.poll() is not None:
            raise SystemExit("Worker exited; inspect .demo/worker.log")
        print(f"Worker started independently, PID {process.pid}. Closing Desk does not stop it.")
    elif action == "status":
        print(json.dumps(status(), indent=2))
    else:
        print("Worker stopped" if stop_worker() else "No owned worker is running")
