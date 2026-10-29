"""Development stack in a clone: up and down. Packaged runtimes use start, stop and restart."""
import typer
from rich.console import Console

from baobab_cli.services.local_runtime import start_local, stop_local
from baobab_cli.services.workspace import resolve_workspace
from baobab_cli.services.operation_lock import workspace_operation

console = Console()


def register(app: typer.Typer) -> None:
    @app.command()
    def up(no_setup: bool = typer.Option(False, help="Use already-built backend and installed client dependencies."),
           skip_tests: bool = typer.Option(False, help="Explicitly skip backend tests during setup."),
           timeout: float = typer.Option(300, min=1, help="Readiness timeout per service, in seconds.")) -> None:
        """Clone: prepare (setup) and start the backend and Desk on loopback."""
        try:
            workspace = resolve_workspace()
            with workspace_operation(workspace):
                start_local(workspace, no_setup=no_setup, skip_tests=skip_tests, timeout=timeout)
        except (ValueError, OSError) as error:
            raise typer.BadParameter(str(error)) from error
        console.print("[green]Baobab is ready[/green]\nDesk: http://127.0.0.1:4200\nAPI: http://127.0.0.1:8080\n"
                      "LOCAL DEVELOPMENT ONLY: actor headers are trusted and demo identities are enabled.\n"
                      "Logs: .baobab/logs/{engine,desk}.out.log\nStop: baobab down")

    @app.command()
    def down() -> None:
        """Clone: stop the backend and Desk. Databases, files and apps are kept."""
        try:
            workspace = resolve_workspace()
            with workspace_operation(workspace):
                stop_local(workspace)
        except (ValueError, OSError) as error:
            raise typer.BadParameter(str(error)) from error
        console.print("Baobab local services stopped; workspace data retained.")
