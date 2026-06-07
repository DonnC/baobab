import platform
import shutil

import typer
from rich.console import Console
from rich.table import Table

from baobab_cli.services.workspace import resolve_workspace

app = typer.Typer(help="Inspect local prerequisites and workspace health.")
console = Console()


@app.callback(invoke_without_command=True)
def doctor() -> None:
    workspace = resolve_workspace()

    table = Table(title="Baobab Doctor")
    table.add_column("Check")
    table.add_column("Result")
    table.add_column("Details")

    table.add_row("Workspace root", "ok", str(workspace.root))
    table.add_row("Python", "ok", platform.python_version())
    table.add_row("Java", "ok" if shutil.which("java") else "missing", shutil.which("java") or "not found")
    table.add_row("Maven wrapper", "ok" if workspace.maven_wrapper.exists() else "missing", str(workspace.maven_wrapper))
    table.add_row("Apps dir", "ok" if workspace.apps_dir.exists() else "missing", str(workspace.apps_dir))
    table.add_row("Server dir", "ok" if workspace.server_dir.exists() else "missing", str(workspace.server_dir))

    console.print(table)
