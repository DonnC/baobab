import platform
import shutil
import subprocess
import sys
from pathlib import Path

import typer
from rich.console import Console
from rich.table import Table

from baobab_cli.services.workspace import resolve_workspace

app = typer.Typer(help="Inspect local prerequisites and workspace health.")
console = Console()


@app.callback(invoke_without_command=True)
def doctor() -> None:
    workspace = resolve_workspace()
    python_version = platform.python_version()
    java_path = shutil.which("java")
    java_version = detect_java_version()
    venv_python = workspace.root / "baobab-cli" / ".venv" / "Scripts" / "python.exe"
    venv_status, venv_details = detect_venv_status(venv_python)

    table = Table(title="Baobab Doctor")
    table.add_column("Check")
    table.add_column("Result")
    table.add_column("Details")

    table.add_row("Workspace root", "ok", str(workspace.root))
    table.add_row("Python", "ok" if sys.version_info >= (3, 10) else "warn", python_version)
    table.add_row("CLI venv", venv_status, venv_details)
    table.add_row(
        "Java",
        "ok" if java_version and java_version >= MINIMUM_JAVA_MAJOR else "warn" if java_path else "missing",
        f"{java_path or 'not found'} | version={java_version or 'unknown'}",
    )
    table.add_row("Maven wrapper", "ok" if workspace.maven_wrapper.exists() else "missing", str(workspace.maven_wrapper))
    table.add_row("pg_dump", "ok" if shutil.which("pg_dump") else "warn", shutil.which("pg_dump") or "not found")
    table.add_row("Apps dir", "ok" if workspace.apps_dir.exists() else "missing", str(workspace.apps_dir))
    table.add_row("Server dir", "ok" if workspace.server_dir.exists() else "missing", str(workspace.server_dir))
    table.add_row("CLI launcher", "ok", str(workspace.root / "baobab-cli" / "baobab.py"))

    console.print(table)


def detect_java_version() -> int | None:
    java_path = shutil.which("java")
    if java_path is None:
        return None

    try:
        completed = subprocess.run(
            [java_path, "-version"],
            capture_output=True,
            text=True, encoding="utf-8", errors="replace",
            check=False,
        )
    except OSError:
        return None

    output = (completed.stderr or completed.stdout).splitlines()
    if not output:
        return None
    version_line = output[0]
    if '"1.' in version_line:
        try:
            return int(version_line.split('"')[1].split(".")[1])
        except (IndexError, ValueError):
            return None
    try:
        return int(version_line.split('"')[1].split(".")[0])
    except (IndexError, ValueError):
        return None


def detect_venv_status(venv_python: Path) -> tuple[str, str]:
    if not venv_python.exists():
        return "missing", str(venv_python)

    try:
        version_completed = subprocess.run(
            [str(venv_python), "-c", "import sys; print('.'.join(map(str, sys.version_info[:3])))"],
            capture_output=True,
            text=True, encoding="utf-8", errors="replace",
            check=False,
        )
    except OSError:
        return "warn", f"{venv_python} | unable to execute"

    version = (version_completed.stdout or "").strip()
    if version_completed.returncode != 0 or not version:
        details = (version_completed.stderr or version_completed.stdout or "unknown error").strip()
        return "warn", f"{venv_python} | {details}"

    pip_completed = subprocess.run(
        [str(venv_python), "-m", "pip", "--version"],
        capture_output=True,
        text=True, encoding="utf-8", errors="replace",
        check=False,
    )
    pip_ready = pip_completed.returncode == 0
    version_ok = tuple(int(part) for part in version.split(".")) >= (3, 10, 0)
    result = "ok" if pip_ready and version_ok else "warn"
    pip_status = "pip ok" if pip_ready else "pip missing"
    return result, f"{venv_python} | version={version} | {pip_status}"
