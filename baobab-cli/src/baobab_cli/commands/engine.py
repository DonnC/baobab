import typer
from rich.console import Console
from rich.panel import Panel

from baobab_cli.services.engine_state import load_engine_state
from baobab_cli.services.workspace import resolve_workspace

app = typer.Typer(help="Control the local Baobab engine.")
console = Console()


@app.command("status")
def engine_status() -> None:
    workspace = resolve_workspace()
    state = load_engine_state(workspace)

    if state is None:
        console.print(Panel("No local engine state recorded yet.", title="Baobab Engine"))
        return

    console.print(
        Panel.fit(
            f"PID: {state.pid or 'unknown'}\nCommand: {state.command}\nWorkspace: {workspace.root}",
            title="Baobab Engine",
        )
    )


@app.command("start")
def engine_start() -> None:
    console.print("[yellow]TODO:[/yellow] local engine start orchestration is scaffolded but not wired yet.")


@app.command("stop")
def engine_stop() -> None:
    console.print("[yellow]TODO:[/yellow] local engine stop orchestration is scaffolded but not wired yet.")


@app.command("restart")
def engine_restart() -> None:
    console.print("[yellow]TODO:[/yellow] local engine restart orchestration is scaffolded but not wired yet.")
