import typer
from rich.console import Console
from rich.panel import Panel

from baobab_cli.services.engine_runtime import is_process_running, restart_engine, start_engine, stop_engine
from baobab_cli.services.engine_state import load_engine_state
from baobab_cli.services.maven import build_modules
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
            f"Running: {'yes' if is_process_running(state.pid) else 'no'}\n"
            f"Command: {state.command}\n"
            f"Jar: {state.jar_path or 'unknown'}\n"
            f"Logs: {state.log_path or 'unknown'}\n"
            f"Workspace: {workspace.root}\n"
            f"Runtime mode: {runtime_mode.mode}",
            title="Baobab Engine",
        )
    )


@app.command("build")
def engine_build(skip_tests: bool = typer.Option(False, "--skip-tests/--with-tests")) -> None:
    workspace = resolve_workspace()
    build_modules(workspace, ["baobab-server"], skip_tests=skip_tests)
    console.print("[green]Built Baobab server[/green]")


@app.command("start")
def engine_start(build: bool = typer.Option(False, "--build", help="Build the server before starting it.")) -> None:
    workspace = resolve_workspace()
    state = load_engine_state(workspace)
    if state and is_process_running(state.pid):
        console.print(f"[yellow]Baobab engine is already running[/yellow] (PID {state.pid})")
        return
    if build:
        build_modules(workspace, ["baobab-server"])
    launched = start_engine(workspace)
    console.print(
        "[green]Started Baobab engine[/green]\n"
        f"PID: {launched.pid}\n"
        f"Jar: {launched.jar_path}\n"
        f"Logs: {launched.log_path}"
    )


@app.command("stop")
def engine_stop(pid: int | None = typer.Option(None, min=1, help='Recover an untracked local engine only after verifying its command line.')) -> None:
    workspace = resolve_workspace()
    state = load_engine_state(workspace)
    if pid is not None:
        from baobab_cli.services.local_runtime import assert_owned
        from baobab_cli.services.maven import server_jar_path
        assert_owned({'pid': pid}, str(server_jar_path(workspace.server_dir)))
    stopped = stop_engine(workspace, pid if pid is not None else (state.pid if state else None))
    if stopped:
        console.print("[green]Stopped Baobab engine[/green]")
    else:
        console.print("[yellow]No running Baobab engine was tracked[/yellow]")


@app.command("restart")
def engine_restart(build: bool = typer.Option(False, "--build", help="Build the server before restarting it.")) -> None:
    workspace = resolve_workspace()
    state = load_engine_state(workspace)
    if build:
        build_modules(workspace, ["baobab-server"])
    launched = restart_engine(workspace, state.pid if state else None)
    console.print(
        "[green]Restarted Baobab engine[/green]\n"
        f"PID: {launched.pid}\n"
        f"Jar: {launched.jar_path}\n"
        f"Logs: {launched.log_path}"
    )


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
