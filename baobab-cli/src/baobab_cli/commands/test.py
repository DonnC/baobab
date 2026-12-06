"""Test commands never reuse the normal engine or its database."""
import typer
from pathlib import Path
from rich.console import Console
from baobab_cli.errors import fail
from baobab_cli.services.workspace import resolve_workspace
from baobab_cli.services.load_testing import run_load_test
from baobab_cli.services.operation_lock import workspace_operation

app = typer.Typer(help="Run isolated tests with disposable databases.")
console = Console()


@app.command('upgrade')
def upgrade_test(baseline: Path = typer.Option(...), candidate: Path = typer.Option(...),
                 app_package: Path | None = typer.Option(None)):
    """Verify packaged PostgreSQL upgrades/restores using only fresh, owned Docker databases."""
    from baobab_cli.services.upgrade_testing import run_upgrade_test
    workspace = resolve_workspace()
    try:
        with workspace_operation(workspace):
            result = run_upgrade_test(workspace, baseline.resolve(), candidate.resolve(), app_package.resolve() if app_package else None)
    except (ValueError, OSError) as error:
        raise fail(str(error)) from None
    console.print(f'Upgrade verification: {result / "verification.md"}')


@app.command("benchmark")
def benchmark(paths: str = typer.Option("rest,service,db-save,db-append,sql-single,sql-batch,notify-service,notify-direct"),
              levels: str = typer.Option("5", help="Comma-separated counts, e.g. 500,1000,2000,5000,10000."),
              duration: int = typer.Option(30, min=1, max=86400),
              spawn_rate: float = typer.Option(500, min=.1),
              batch_size: int = typer.Option(1, min=1, max=100, help="Same row/message count for each internal call. REST is always one row/request."),
              repetitions: int = typer.Option(1, min=1, max=10),
              label: str = typer.Option("call-matrix", help="Baseline/candidate build description; does not change semantics."),
              database: str = typer.Option("h2"),
              build: bool = typer.Option(True, "--build/--no-build"),
              timeout: int = typer.Option(180, min=1)) -> None:
    """Compare explicit lifecycle/bypass paths with a fresh DB per matrix cell; retain failures."""
    from baobab_cli.services.call_benchmarks import run_matrix
    try:
        workspace = resolve_workspace()
        with workspace_operation(workspace):
            result = run_matrix(workspace, paths=paths, levels=levels, duration=duration, spawn_rate=spawn_rate,
                                batch_size=batch_size, repetitions=repetitions, database=database,
                                build=build, timeout=timeout, label=label)
    except (ValueError, OSError) as error:
        raise fail(str(error)) from error
    console.print(f"Comparison: {result / 'comparison.md'}")


@app.command("automation")
def automation(build: bool = typer.Option(True, "--build/--no-build", help="Build and run backend regression tests first."),
               timeout: int = typer.Option(180, min=1, help="Test server startup timeout in seconds."),
               database: str = typer.Option("h2", help="h2 or postgres (owns a fresh Docker container; never reuses existing DBs)."),
               desk: bool = typer.Option(False, "--desk", help="Also sign in to the built Desk in a browser and check the automation screens."),
               live: bool = typer.Option(False, "--live", help="Also run bots against real public practice sites (needs internet)."),
               gui: bool = typer.Option(False, "--gui", help="Also run a bot that needs a screen, in a visible browser window.")) -> None:
    """Start an isolated server with automation on and drive a run through `baobab rpa` commands."""
    from baobab_cli.services.automation_testing import run_automation_test
    try:
        workspace = resolve_workspace()
        with workspace_operation(workspace):
            result = run_automation_test(workspace, build=build, timeout=timeout, database=database, desk=desk, live=live, gui=gui)
    except (ValueError, OSError) as error:
        raise fail(str(error)) from error
    console.print(f"Automation check passed. Results: {result}")


@app.command("load")
def load(users: int = typer.Option(5, min=1, max=10000),
         spawn_rate: float = typer.Option(2, min=0.1),
         duration: int = typer.Option(30, min=1, max=86400, help="Load duration in seconds, excluding setup."),
         scenario: str = typer.Option("mixed", help="read, mixed or security"),
         label: str = typer.Option("framework-api", help="Describe the measured build, e.g. before-cache or after-cache."),
         database: str = typer.Option("h2", help="h2 or postgres (owns a fresh Docker container; never reuses existing DBs)."),
         build: bool = typer.Option(True, "--build/--no-build", help="Build and run backend regression tests first."),
         timeout: int = typer.Option(180, min=1, help="Test server startup timeout in seconds.")) -> None:
    """Launch an isolated H2/PostgreSQL server, verify auth, run Locust and clean up."""
    try:
        workspace = resolve_workspace()
        with workspace_operation(workspace):
            result = run_load_test(workspace, users=users, spawn_rate=spawn_rate,
                                   duration=duration, scenario=scenario, build=build, timeout=timeout, label=label, database=database)
    except (ValueError, OSError) as error:
        raise fail(str(error)) from error
    console.print(f"Results: {result}")


@app.command("report")
def report() -> None:
    """Regenerate per-run benchmark notes and the comparison table, including failed runs."""
    import json
    from baobab_cli.services.benchmark_reports import write_benchmark_report, write_comparison_report
    workspace = resolve_workspace()
    with workspace_operation(workspace):
        root = workspace.config_dir / "test-runs"
        for path in root.glob("*/run.json"):
            write_benchmark_report(path.parent, json.loads(path.read_text(encoding="utf-8")))
        from baobab_cli.services.call_benchmarks import write_matrix_report
        for path in root.glob("matrix-*/matrix.json"):
            write_matrix_report(path.parent, json.loads(path.read_text(encoding="utf-8")))
        target = write_comparison_report(root, root / "comparison.md")
    console.print(f"Comparison: {target}")


@app.command("run")
def run(portals: bool = typer.Option(True, '--portals/--no-portals', help='Also run installed Angular portal browser tests.')) -> None:
    """Run Java and CLI regression tests; Java integration tests use isolated H2."""
    import subprocess
    import sys
    from baobab_cli.services.maven import build_modules
    from baobab_cli.services.installed_apps_state import load_installed_apps_state
    from baobab_cli.services.portals import build_installed_portals, test_portal_sdk
    from baobab_cli.services.portal_example import test_portal
    workspace = resolve_workspace()
    try:
        with workspace_operation(workspace):
            built_portals = build_installed_portals(workspace)
            modules = [f"baobab-apps/{entry.artifact_id}" for entry in load_installed_apps_state(workspace).apps
                       if entry.installed and entry.enabled]
            build_modules(workspace, [*modules, "baobab-server"])
            subprocess.run([sys.executable, "-m", "unittest", "discover", "-s", "baobab-cli/tests", "-t", "baobab-cli"],
                           cwd=workspace.root, check=True)
            test_portal_sdk(workspace)
            if portals:
                for owner, name in built_portals:
                    test_portal(workspace, owner, name)
    except (ValueError, OSError, subprocess.CalledProcessError) as error:
        raise fail(str(error)) from error
    console.print("Backend, CLI and requested portal tests passed.")


@app.command("cli")
def cli_tests() -> None:
    """Run just CLI regressions without rebuilding already-verified Java modules."""
    import subprocess
    import sys
    workspace = resolve_workspace()
    try:
        with workspace_operation(workspace):
            subprocess.run([sys.executable, "-m", "unittest", "discover", "-s", "baobab-cli/tests", "-t", "baobab-cli"],
                           cwd=workspace.root, check=True)
    except (ValueError, OSError, subprocess.CalledProcessError) as error:
        raise fail(str(error)) from error
    console.print("CLI tests passed.")


@app.command("import")
def data_import(database: str = typer.Option("h2", help="h2 or postgres; PostgreSQL uses an owned disposable container."),
                review: bool = typer.Option(False, help="Start a Project/Task-only scratch Desk for human review; stop with baobab down."),
                desk: bool = typer.Option(False, help="Check the running isolated review in a browser and capture screenshots."),
                performance: bool = typer.Option(False, help="Measure five concurrent submitters with 500 rows each, outside CI.")) -> None:
    """Verify background Project/Task imports, isolation, conflicts, controls and row checkpoints."""
    from baobab_cli.services.import_testing import run_import_test, start_import_review
    try:
        workspace = resolve_workspace()
        with workspace_operation(workspace):
            if desk:
                from baobab_cli.services.import_desk_check import check_import_desk
                result = check_import_desk(workspace)
            else:
                result = start_import_review(workspace) if review else run_import_test(workspace, database, performance=performance)
    except (ValueError, OSError) as error:
        raise fail(str(error)) from error
    if review and not desk:
        console.print(f"Import review: http://127.0.0.1:4200/desk/imports/Project\nScratch data: {result}\nStop: baobab down")
    else:
        console.print(f"Import checks passed. Results: {result}")
