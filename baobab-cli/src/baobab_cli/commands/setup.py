import typer
from rich.console import Console

from baobab_cli.errors import fail
from baobab_cli.services.local_setup import run_local_setup
from baobab_cli.services.workspace import resolve_workspace
from baobab_cli.services.operation_lock import workspace_operation
from baobab_cli.services.local_runtime import load_state

console = Console()


def register(root: typer.Typer) -> None:
    @root.command("setup")
    def setup(skip_tests: bool = typer.Option(False, "--skip-tests", help="Skip backend tests; not recommended for first setup."),
              example: list[str] = typer.Option([], "--example", help="Optional examples: task, java-rpa-playwright (native app), python-rpa-selenium (standalone); repeatable."),
              no_examples: bool = typer.Option(False, "--no-examples", help="Skip the first-setup example app prompt.")) -> None:
        """Prepare a clone for development: install dependencies, test and build. Does not start anything."""
        try:
            workspace = resolve_workspace()
            with workspace_operation(workspace):
                if load_state(workspace, "engine") or load_state(workspace, "desk"):
                    raise ValueError("Stop the running services with `baobab down` before rebuilding.")
                result = run_local_setup(workspace, skip_tests=skip_tests, examples=example, no_examples=no_examples)
        except (ValueError, OSError) as error:
            raise fail(str(error)) from error

        console.print(
            "[green]Baobab setup complete[/green]\n"
            f"Workspace: {result.workspace_root}\n"
            "Dependencies: installed from the committed client lockfile\n"
            "Apps: only installed apps were built\n"
            "Next: baobab up --no-setup"
        )
