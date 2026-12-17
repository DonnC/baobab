from pathlib import Path
import subprocess

import typer
from rich.console import Console

from baobab_cli.errors import fail
from baobab_cli.interaction import choose, prompt
from baobab_cli.services.app_manifest import discover_apps
from baobab_cli.services.portals import (register_portal, build_portal, stage_portal, serve_portal, create_portal,
                                         load_manifest, module_for, validate_name, validate_prefix)
from baobab_cli.services.workspace import resolve_workspace
from baobab_cli.services.portal_testing import test_portal
from baobab_cli.services.portals import install_portal

app = typer.Typer(help='Develop and ship independent Angular or other SPA portals with Baobab apps.')
console = Console()

App = typer.Option(None, '--app', help='The app that owns the portal, for example task. Asked for when left out.')
Name = typer.Option(None, '--name', help="The portal's name, for example customer. Asked for when left out.")
Address = typer.Option(None, '--path', help='Where people open it, for example /customer. Suggested from the name when left out.')


def checked(validate):
    """A wrong answer is explained and asked again."""
    def answer(value: str) -> str:
        try:
            return validate(str(value).strip())
        except ValueError as error:
            raise typer.BadParameter(str(error)) from error
    return answer


def pick_app(workspace, owner: str | None, with_portals: bool = False) -> str:
    if owner:
        return owner
    apps = {item.app_id: f'{item.app_label} ({item.app_id})' for item in discover_apps(workspace)
            if not with_portals or load_manifest(item.manifest_path.parents[3])['portals']}
    if not apps:
        raise ValueError('No app here has a portal yet. Add one with baobab portal create.' if with_portals
                         else 'There is no app here yet. Create one with baobab app create.')
    return choose('App', apps, '--app')


def pick(workspace, owner: str | None, name: str | None) -> tuple[str, str]:
    """The portal a command is about; with one app or one portal there is nothing to ask."""
    owner = pick_app(workspace, owner, with_portals=True)
    if name:
        return owner, name
    portals = {item['id']: f"{item['id']} at {item['prefix']}/" for item in load_manifest(module_for(workspace, owner))['portals']}
    if not portals:
        raise ValueError(f'{owner} has no portal yet. Add one with baobab portal create --app {owner}.')
    return owner, choose('Portal', portals, '--name')


def describe(workspace, owner: str | None, name: str | None, address: str | None) -> tuple[str, str, str]:
    """What a new portal needs: its app, its name and where people open it."""
    owner = pick_app(workspace, owner)
    name = name or prompt('Portal name, for example customer', option='--name', value_proc=checked(validate_name))
    address = address or prompt('Path people open it at', default=f'/{name}', value_proc=checked(validate_prefix))
    return owner, name, address


@app.command('sdk-test')
def sdk_test() -> None:
    """Test the single framework-owned browser SDK; no business database is used."""
    from baobab_cli.services.portals import test_portal_sdk
    try:
        test_portal_sdk(resolve_workspace())
    except (ValueError, OSError, subprocess.CalledProcessError) as error:
        raise fail(str(error)) from error
    console.print('Framework portal SDK tests passed.')


@app.command('configure')
def configure(owner: str | None = App, name: str | None = Name) -> None:
    """Configure an existing Angular portal with the shared SDK and Tailwind; preserve source."""
    from baobab_cli.services.portals import portal_source, configure_angular_portal
    try:
        workspace = resolve_workspace()
        owner, name = pick(workspace, owner, name)
        source, _ = portal_source(workspace, owner, name)
        if not (source / 'angular.json').is_file():
            raise ValueError('This command configures Angular portals only.')
        configure_angular_portal(workspace, source)
    except (ValueError, OSError) as error:
        raise fail(str(error)) from error
    console.print('Shared SDK and Tailwind configured. Run portal install --update-lock, then import @baobab/portal-sdk.')


@app.command('e2e')
def e2e(owner: str | None = App, name: str | None = Name, timeout: int = typer.Option(180, min=1)) -> None:
    """Run the portal's own `e2e` script against a new owned H2 database; retain its results."""
    from baobab_cli.services.portal_e2e import run_portal_e2e
    from baobab_cli.services.operation_lock import workspace_operation
    workspace = resolve_workspace()
    try:
        owner, name = pick(workspace, owner, name)
        with workspace_operation(workspace):
            result = run_portal_e2e(workspace, owner, name, timeout)
    except (ValueError, OSError, subprocess.SubprocessError) as error:
        raise fail(str(error)) from error
    console.print(f'Portal end-to-end checks passed. Results and screenshots: {result}')


@app.command('format')
def format_source(owner: str | None = App, name: str | None = Name) -> None:
    """Run the frontend workspace's own format script."""
    from baobab_cli.services.portals import portal_source
    from baobab_cli.services.node_runtime import run_npm
    try:
        workspace = resolve_workspace()
        owner, name = pick(workspace, owner, name)
        source, _ = portal_source(workspace, owner, name)
        run_npm(['run', 'format'], cwd=source)
    except ValueError as error:
        raise fail(str(error)) from error
    console.print('Portal source formatted.')


@app.command('install')
def install(owner: str | None = App, name: str | None = Name, update_lock: bool = typer.Option(False, '--update-lock')) -> None:
    """Install this portal's own locked dependencies (or intentionally refresh its lockfile)."""
    try:
        workspace = resolve_workspace()
        owner, name = pick(workspace, owner, name)
        install_portal(workspace, owner, name, update_lock)
    except ValueError as error:
        raise fail(str(error)) from error
    console.print('Portal dependencies installed.')


@app.command('test')
def test(owner: str | None = App, name: str | None = Name) -> None:
    """Run the portal's Angular unit tests in a headless browser (no business database)."""
    try:
        workspace = resolve_workspace()
        owner, name = pick(workspace, owner, name)
        test_portal(workspace, owner, name)
    except (ValueError, subprocess.CalledProcessError) as error:
        raise fail(str(error)) from error
    console.print('Portal browser unit tests passed. Run test run separately for isolated backend/CLI regressions.')


@app.command('create')
def create(owner: str | None = App, name: str | None = Name, prefix: str | None = Address,
           install: bool = typer.Option(True, '--install/--no-install')) -> None:
    """Create an independent Angular workspace and register its hosted URL prefix."""
    try:
        workspace = resolve_workspace()
        owner, name, prefix = describe(workspace, owner, name, prefix)
        source = create_portal(workspace, owner, name, prefix, install)
    except (ValueError, subprocess.CalledProcessError) as error:
        raise fail(str(error)) from error
    console.print(f'Created Angular portal at {source}.\n'
                  f'Work on it: baobab portal dev --app {owner} --name {name}\n'
                  f'Ship it: baobab portal build --app {owner} --name {name}')


@app.command('register')
def register(
    owner: str | None = App, name: str | None = Name, prefix: str | None = Address,
    source: Path = typer.Option(..., '--source', help='The frontend folder, inside the app.'),
) -> None:
    """Register an existing frontend workspace inside its owning app."""
    try:
        workspace = resolve_workspace()
        owner, name, prefix = describe(workspace, owner, name, prefix)
        portal = register_portal(workspace, owner, name, prefix, source)
    except ValueError as error:
        raise fail(str(error)) from error
    console.print(f"Registered {name} at {portal['prefix']}/. Build before restarting Baobab.")


@app.command('build')
def build(owner: str | None = App, name: str | None = Name) -> None:
    """Build Angular with the correct base URL and stage browser assets for app packaging."""
    try:
        workspace = resolve_workspace()
        owner, name = pick(workspace, owner, name)
        destination = build_portal(workspace, owner, name)
    except (ValueError, subprocess.CalledProcessError) as error:
        raise fail(str(error)) from error
    console.print(f'Portal staged at {destination}. Package the owning app and restart the server to register new routes.')


@app.command('stage')
def stage(
    owner: str | None = App, name: str | None = Name,
    directory: Path = typer.Option(..., '--directory', help='The folder the frontend was built to.'),
) -> None:
    """Stage an already-built SPA (Angular, React, Vue, etc.). Never publishes business data."""
    try:
        workspace = resolve_workspace()
        owner, name = pick(workspace, owner, name)
        destination = stage_portal(workspace, owner, name, directory)
    except ValueError as error:
        raise fail(str(error)) from error
    console.print(f'Portal staged at {destination}')


@app.command('dev')
def dev(owner: str | None = App, name: str | None = Name, port: int = 4300, backend: str = 'http://127.0.0.1:8080') -> None:
    """Run Angular locally with API proxying; Ctrl+C stops this foreground dev server."""
    try:
        workspace = resolve_workspace()
        owner, name = pick(workspace, owner, name)
        serve_portal(workspace, owner, name, port, backend)
    except (ValueError, subprocess.CalledProcessError) as error:
        raise fail(str(error)) from error
