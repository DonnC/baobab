import typer
from rich.console import Console

from baobab_cli.services.local_setup import TASK_APP_ARTIFACT, VANT_PACKAGE_TAG, run_local_setup
from baobab_cli.services.workspace import resolve_workspace

app = typer.Typer(help="Bootstrap a Baobab workspace for local development.")
console = Console()


@app.command("local")
def setup_local() -> None:
    workspace = resolve_workspace()
    try:
        result = run_local_setup(workspace)
    except ValueError as error:
        raise typer.BadParameter(str(error)) from error

    git_line = (
        "Workspace repo: pulled latest changes"
        if result.git_sync.attempted and result.git_sync.updated
        else "Workspace repo: already up to date"
        if result.git_sync.attempted
        else f"Workspace repo: {result.git_sync.skipped_reason}"
    )
    console.print(
        "[green]Baobab local setup complete[/green]\n"
        f"Workspace: {result.workspace_root}\n"
        f"{git_line}\n"
        f"Vant Flow: npm install vant-flow@{VANT_PACKAGE_TAG}\n"
        f"Reference app: {TASK_APP_ARTIFACT}\n"
        "Next steps:\n"
        "- baobab engine start\n"
        "- npm --prefix baobab-client start"
    )
