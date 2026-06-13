import typer
from rich.console import Console
from rich.panel import Panel

from baobab_cli.services.engine_state import load_engine_state
from baobab_cli.services.runtime_mode import get_runtime_mode, set_runtime_mode
from baobab_cli.services.workspace import resolve_workspace

app = typer.Typer(help="Control the local Baobab engine.")
console = Console()


@app.command("status")
def engine_status() -> None:
    workspace = resolve_workspace()
    state = load_engine_state(workspace)
    runtime_mode = get_runtime_mode(workspace)

    if state is None:
        console.print(Panel(
            f"No local engine state recorded yet.\nRuntime mode: {runtime_mode.mode}",
            title="Baobab Engine",
        ))
        return

    console.print(
        Panel.fit(
            f"PID: {state.pid or 'unknown'}\n"
            f"Command: {state.command}\n"
            f"Workspace: {workspace.root}\n"
            f"Runtime mode: {runtime_mode.mode}",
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


@app.command("mode")
def engine_mode(mode: str | None = typer.Argument(None, help="builder or live")) -> None:
    workspace = resolve_workspace()
    if mode is None:
        state = get_runtime_mode(workspace)
        console.print(f"Baobab runtime mode is [bold]{state.mode}[/bold] ({state.config_path})")
        return

    try:
        state = set_runtime_mode(workspace, mode)
    except ValueError as error:
        raise typer.BadParameter(str(error)) from error
    console.print(f"[green]Set Baobab runtime mode[/green] to {state.mode} in {state.config_path}")
