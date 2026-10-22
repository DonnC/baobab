import typer
from rich.console import Console

from baobab_cli.services.local_setup import run_local_setup
from baobab_cli.services.workspace import resolve_workspace
from baobab_cli.services.operation_lock import workspace_operation
from baobab_cli.services.local_runtime import load_state

app = typer.Typer(help="Bootstrap a Baobab workspace for local development.")
console = Console()


@app.command("local")
def setup_local(skip_tests: bool = typer.Option(False, help="Explicitly skip backend tests; not recommended for first setup.")) -> None:
    workspace = resolve_workspace()
    try:
        with workspace_operation(workspace):
            if load_state(workspace, "engine") or load_state(workspace, "desk"):
                raise ValueError("Stop the tracked services with python baobab.py down before rebuilding.")
            result = run_local_setup(workspace, skip_tests=skip_tests)
    except (ValueError, OSError) as error:
        raise typer.BadParameter(str(error)) from error

    console.print(
        "[green]Baobab local setup complete[/green]\n"
        f"Workspace: {result.workspace_root}\n"
        "Dependencies: installed from the committed client lockfile; Git checkout unchanged\n"
        "Apps: only explicitly installed apps were built; no example was auto-installed\n"
        "Next steps:\n"
        "- python baobab.py up --no-setup"
    )
