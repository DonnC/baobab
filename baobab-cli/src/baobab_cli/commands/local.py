"""Development stack in a clone: up, dev and down. Packaged runtimes use start, stop and restart."""
import contextlib

import typer
from rich.console import Console

from baobab_cli.errors import fail
from baobab_cli.services.local_runtime import start_local, stop_local
from baobab_cli.services.workspace import resolve_workspace
from baobab_cli.services.operation_lock import workspace_operation

console = Console()


def register(app: typer.Typer) -> None:
    @app.command()
    def up(no_setup: bool = typer.Option(False, "--no-setup", help="Use already-built backend and installed client dependencies."),
           skip_tests: bool = typer.Option(False, "--skip-tests", help="Explicitly skip backend tests during setup."),
           timeout: float = typer.Option(300, min=1, help="Readiness timeout per service, in seconds.")) -> None:
        """Clone: prepare (setup) and start the backend and Desk on loopback."""
        try:
            workspace = resolve_workspace()
            with workspace_operation(workspace):
                start_local(workspace, no_setup=no_setup, skip_tests=skip_tests, timeout=timeout)
        except (ValueError, OSError) as error:
            raise fail(str(error)) from error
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
            raise fail(str(error)) from error
        console.print("Baobab local services stopped; workspace data retained.")

    @app.command()
    def dev(interval: float = typer.Option(1.0, min=0.2, help="Seconds between checks for changed sources.")) -> None:
        """Clone: start Baobab, then rebuild and restart the backend when you change Java or metadata.

        Saves from Desk's form builder are already live in the running backend, so they do not restart it.
        """
        from baobab_cli.services.dev_loop import SERVER, run_dev
        from baobab_cli.services.local_runtime import restart_local_engine, stop_local_engine
        from baobab_cli.services.maven import build_modules, server_jar_path
        from baobab_cli.services.operation_lock import dev_watcher_lock
        session = contextlib.ExitStack()
        try:
            workspace = resolve_workspace()
            session.enter_context(dev_watcher_lock(workspace))
            try:
                server_jar_path(workspace.server_dir)
                built = True
            except ValueError:
                built = False
            with workspace_operation(workspace):
                start_local(workspace, no_setup=built)
        except (ValueError, OSError) as error:
            session.close()
            raise fail(str(error)) from error

        def build(workspace, modules):
            with workspace_operation(workspace):
                if SERVER in modules:
                    stop_local_engine(workspace)  # Windows locks the running server JAR.
                console.print(f"Rebuilding {', '.join(modules)} (tests skipped)...")
                build_modules(workspace, modules, skip_tests=True)

        def restart(workspace):
            with workspace_operation(workspace):
                restart_local_engine(workspace)

        def report(cycle):
            if cycle.succeeded:
                console.print(f"[green]{cycle.message}[/green]: {', '.join(cycle.modules)}")
            else:
                console.print("[red]Not restarted.[/red] Fix the problem and save again.")
                console.print(cycle.message, markup=False)

        console.print("[green]Baobab is ready[/green]\nDesk: http://127.0.0.1:4200 (reloads on frontend changes)\n"
                      "Watching core, server and installed apps for Java and metadata changes. Ctrl+C stops watching.")
        with session:
            try:
                run_dev(workspace, build=build, restart=restart, report=report, interval=interval)
            except KeyboardInterrupt:
                console.print("Stopped watching. Baobab is still running; `baobab down` stops it.")
