import platform
import shutil
import subprocess
import sys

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

    table = Table(title="Baobab Doctor")
    table.add_column("Check")
    table.add_column("Result")
    table.add_column("Details")

    table.add_row("Workspace root", "ok", str(workspace.root))
    table.add_row("Python", "ok" if sys.version_info >= (3, 11) else "warn", python_version)
    table.add_row(
        "Java",
        "ok" if java_version and java_version >= 17 else "warn" if java_path else "missing",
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
            text=True,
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
