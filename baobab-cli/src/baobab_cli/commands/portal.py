from pathlib import Path
import subprocess

import typer
from rich.console import Console

from baobab_cli.services.portals import register_portal, build_portal, stage_portal, serve_portal, create_portal
from baobab_cli.services.workspace import resolve_workspace
from baobab_cli.services.portal_example import seed_task_portal, test_portal
from baobab_cli.services.portals import install_portal

app = typer.Typer(help='Develop and ship independent Angular or other SPA portals with Baobab apps.')
console = Console()


@app.command('sdk-test')
def sdk_test() -> None:
    """Test the single framework-owned browser SDK; no business database is used."""
    from baobab_cli.services.portals import test_portal_sdk
    try:
        test_portal_sdk(resolve_workspace())
    except (ValueError, OSError, subprocess.CalledProcessError) as error:
        raise typer.BadParameter(str(error)) from error
    console.print('Framework portal SDK tests passed.')


@app.command('configure')
def configure(owner: str, name: str) -> None:
    """Configure an existing Angular portal with the shared SDK and Tailwind; preserve source."""
    from baobab_cli.services.portals import portal_source, configure_angular_portal
    try:
        workspace = resolve_workspace()
        source, _ = portal_source(workspace, owner, name)
        if not (source / 'angular.json').is_file():
            raise ValueError('This command configures Angular portals only.')
        configure_angular_portal(workspace, source)
    except (ValueError, OSError) as error:
        raise typer.BadParameter(str(error)) from error
    console.print('Shared SDK and Tailwind configured. Run portal install --update-lock, then import @baobab/portal-sdk.')


@app.command('e2e')
def e2e(owner: str, name: str, timeout: int = typer.Option(180, min=1)) -> None:
    """Run the Task portal's real browser workflow against a new owned H2 database; retain screenshots."""
    from baobab_cli.services.portal_e2e import run_portal_e2e
    from baobab_cli.services.operation_lock import workspace_operation
    workspace = resolve_workspace()
    try:
        with workspace_operation(workspace):
            result = run_portal_e2e(workspace, owner, name, timeout)
    except (ValueError, OSError, subprocess.SubprocessError) as error:
        raise typer.BadParameter(str(error)) from error
    console.print(f'Portal end-to-end checks passed. Results and screenshots: {result}')


@app.command('format')
def format_source(owner: str, name: str) -> None:
    """Run the frontend workspace's own format script."""
    from baobab_cli.services.portals import portal_source
    from baobab_cli.services.node_runtime import run_npm
    try:
        source, _ = portal_source(resolve_workspace(), owner, name)
        run_npm(['run', 'format'], cwd=source)
    except ValueError as error:
        raise typer.BadParameter(str(error)) from error
    console.print('Portal source formatted.')


@app.command('install')
def install(owner: str, name: str, update_lock: bool = typer.Option(False, '--update-lock')) -> None:
    """Install this portal's own locked dependencies (or intentionally refresh its lockfile)."""
    try:
        install_portal(resolve_workspace(), owner, name, update_lock)
    except ValueError as error:
        raise typer.BadParameter(str(error)) from error
    console.print('Portal dependencies installed.')


@app.command('test')
def test(owner: str, name: str) -> None:
    """Run the portal's Angular unit tests in a headless browser (no business database)."""
    try:
        test_portal(resolve_workspace(), owner, name)
    except (ValueError, subprocess.CalledProcessError) as error:
        raise typer.BadParameter(str(error)) from error
    console.print('Portal browser unit tests passed. Run test run separately for isolated backend/CLI regressions.')


@app.command('seed-demo')
def seed_demo(owner: str, name: str, backend: str = 'http://127.0.0.1:8080', tenant: str = 'default',
              username: str = 'developer@baobab.local',
              password: str = typer.Option(..., envvar='BAOBAB_PORTAL_PASSWORD', prompt=True, hide_input=True)) -> None:
    """Opt-in Task example data on a loopback development server. Never overwrites existing records."""
    try:
        result = seed_task_portal(owner, name, backend, tenant, username, password)
    except (ValueError, OSError) as error:
        raise typer.BadParameter(str(error)) from error
    console.print(f"Demo ready: created {result['projects_created']} projects and {result['tasks_created']} tasks; existing records preserved.")


@app.command('create')
def create(owner: str, name: str, prefix: str, install: bool = typer.Option(True, '--install/--no-install')) -> None:
    """Create an independent Angular workspace and register its hosted URL prefix."""
    try:
        source = create_portal(resolve_workspace(), owner, name, prefix, install)
    except (ValueError, subprocess.CalledProcessError) as error:
        raise typer.BadParameter(str(error)) from error
    console.print(f'Created Angular portal at {source}. Use portal dev to work locally, then portal build to ship.')


@app.command('register')
def register(owner: str, name: str, prefix: str, source: Path) -> None:
    """Register an existing frontend workspace inside its owning app."""
    try:
        portal = register_portal(resolve_workspace(), owner, name, prefix, source)
    except ValueError as error:
        raise typer.BadParameter(str(error)) from error
    console.print(f"Registered {name} at {portal['prefix']}/. Build before restarting Baobab.")


@app.command('build')
def build(owner: str, name: str) -> None:
    """Build Angular with the correct base URL and stage browser assets for app packaging."""
    try:
        destination = build_portal(resolve_workspace(), owner, name)
    except (ValueError, subprocess.CalledProcessError) as error:
        raise typer.BadParameter(str(error)) from error
    console.print(f'Portal staged at {destination}. Package the owning app and restart the server to register new routes.')


@app.command('stage')
def stage(owner: str, name: str, directory: Path) -> None:
    """Stage an already-built SPA (Angular, React, Vue, etc.). Never publishes business data."""
    try:
        destination = stage_portal(resolve_workspace(), owner, name, directory)
    except ValueError as error:
        raise typer.BadParameter(str(error)) from error
    console.print(f'Portal staged at {destination}')


@app.command('dev')
def dev(owner: str, name: str, port: int = 4300, backend: str = 'http://127.0.0.1:8080') -> None:
    """Run Angular locally with API proxying; Ctrl+C stops this foreground dev server."""
    try:
        serve_portal(resolve_workspace(), owner, name, port, backend)
    except (ValueError, subprocess.CalledProcessError) as error:
        raise typer.BadParameter(str(error)) from error
