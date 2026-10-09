"""Development builds and compiled-only production operations."""
from pathlib import Path
import subprocess
import sys
import functools
import zipfile
import json
from urllib.request import urlopen
from urllib.error import HTTPError
import typer
from rich.console import Console
from baobab_cli.services.workspace import resolve_workspace
from baobab_cli.services.operation_lock import workspace_operation
from baobab_cli.services import release
from baobab_cli.services import operator

app = typer.Typer(help='Build compiled releases and operate a source-free production runtime.')
console = Console()
upgrade_app = typer.Typer(help='Guarded additive PostgreSQL upgrades with matched restore/rehearsal evidence.')
app.add_typer(upgrade_app, name='upgrade')


def command_errors(function):
    @functools.wraps(function)
    def wrapped(*args, **kwargs):
        try:
            return function(*args, **kwargs)
        except (ValueError, OSError, zipfile.BadZipFile, subprocess.CalledProcessError) as error:
            raise typer.BadParameter(str(error)) from None
        except (KeyError, TypeError, AttributeError):
            raise typer.BadParameter('Invalid release/configuration/snapshot structure; diagnostics redacted.') from None
    return wrapped


@app.command('cli')
@command_errors
def build_cli(output: Path = typer.Option(..., help='Directory for the installable CLI wheel.')):
    """Build the operator CLI as a wheel; production does not need a Git checkout."""
    workspace = resolve_workspace()
    output = output.expanduser().resolve(); output.mkdir(parents=True, exist_ok=True)
    with workspace_operation(workspace):
        subprocess.run([sys.executable, '-m', 'pip', 'wheel', '--no-deps', '--wheel-dir', str(output),
                        str(workspace.root / 'baobab-cli')], check=True)
    console.print(f'Install the CLI wheel on the production host: {output}')


@app.command('app')
@command_errors
def build_app(name: str, output: Path = typer.Option(...), build: bool = typer.Option(True, '--build/--no-build')):
    workspace = resolve_workspace()
    with workspace_operation(workspace):
        console.print(release.package_compiled_app(workspace, name, output, build=build))


@app.command('server')
@command_errors
def build_server(output: Path = typer.Option(...), build: bool = typer.Option(True, '--build/--no-build')):
    workspace = resolve_workspace()
    with workspace_operation(workspace): console.print(release.package_server(workspace, output, build=build))


@app.command('setup')
@command_errors
def setup(package: Path, target: Path = typer.Option(...)):
    release.read_bundle(package, 'server')
    if (target.expanduser().resolve() / 'runtime/server.jar').exists():
        from baobab_cli.services.upgrade_safety import require_mutation_allowed
        require_mutation_allowed(release.runtime_workspace(target))
    workspace = release.runtime_workspace(target, create=True)
    with workspace_operation(workspace): release.setup_runtime(package, target)
    console.print(f'Compiled runtime installed: {workspace.root}. Configure .baobab/production.properties before start.')


@app.command('install')
@command_errors
def install(package: Path, target: Path = typer.Option(...), restart: bool = typer.Option(True, '--restart/--no-restart'),
            port: int | None = typer.Option(None, min=1024, max=65535)):
    workspace = release.runtime_workspace(target)
    # Validate before stopping a working runtime.
    release.read_bundle(package, 'app')
    with workspace_operation(workspace):
        console.print(operator.install(workspace, package, restart, port))


@app.command('start')
@command_errors
def start(target: Path = typer.Option(...), port: int | None = typer.Option(None, min=1024, max=65535)):
    workspace = release.runtime_workspace(target)
    with workspace_operation(workspace): console.print(operator.lifecycle(workspace, 'start', port))


@app.command('stop')
@command_errors
def stop(target: Path = typer.Option(...)):
    workspace = release.runtime_workspace(target)
    with workspace_operation(workspace): operator.lifecycle(workspace, 'stop')
    console.print('Runtime stopped.')


@app.command('status')
@command_errors
def status(target: Path = typer.Option(...), port: int | None = typer.Option(None, min=1024, max=65535)):
    """Check installed artifacts and public routes without credentials or record writes."""
    workspace = release.runtime_workspace(target)
    release.validate_runtime(workspace)
    settings = operator.settings(workspace)
    host = f'http://127.0.0.1:{port or settings["port"]}{settings["context_path"]}'
    paths = ['/actuator/health/readiness']
    if (workspace.server_dir / 'desk/index.html').is_file(): paths.append('/desk-ui/login')
    for manifest in sorted(workspace.apps_dir.glob('*/baobab/portals.json')):
        paths.extend(item['prefix'] + '/' for item in json.loads(manifest.read_text(encoding='utf-8'))['portals'])
    result = {}
    for path in paths:
        with urlopen(host + path, timeout=10) as response:
            result[path] = response.status
            if path.startswith('/actuator') and json.load(response).get('status') != 'UP':
                raise ValueError('Runtime readiness is not UP')
    try:
        with urlopen(host + '/api/document/User', timeout=10) as response:
            raise ValueError(f'Protected document API unexpectedly returned {response.status} anonymously')
    except HTTPError as error:
        if error.code != 401: raise ValueError(f'Expected anonymous API denial; received {error.code}')
        result['anonymous document API'] = '401 (protected)'
    console.print({'runtime': str(workspace.root), 'checksums': 'verified', 'routes': result})


@app.command('verify')
@command_errors
def verify(target: Path = typer.Option(...), context_path: str = typer.Option('', help='Verify a URL mount such as /baobab.')):
    """Test deployed JARs/portals with a separate database, never production records."""
    from baobab_cli.services.portal_e2e import run_portal_e2e
    runtime = release.runtime_workspace(target)
    release.validate_runtime(runtime)
    workspace = resolve_workspace()
    with workspace_operation(runtime):
        console.print(run_portal_e2e(workspace, 'task', 'operations', runtime=runtime, context_path=context_path))


@upgrade_app.command('identity')
@command_errors
def upgrade_identity(target: Path = typer.Option(...)):
    """Print exact framework+app identity and sequential upgrade epoch for publisher contracts."""
    from baobab_cli.services.upgrade_safety import identity
    workspace = release.runtime_workspace(target)
    release.validate_runtime(workspace)
    console.print_json(data=identity(workspace))


@upgrade_app.command('prepare')
@command_errors
def upgrade_prepare(target: Path = typer.Option(...), contract: Path = typer.Option(...),
                    package: list[Path] = typer.Option(...), snapshot: Path = typer.Option(...),
                    writers_paused: bool = typer.Option(False)):
    """Snapshot a STOPPED PostgreSQL runtime and verify the exact supported upgrade contract."""
    from baobab_cli.services.upgrade_safety import prepare
    workspace = release.runtime_workspace(target)
    with workspace_operation(workspace):
        console.print(prepare(workspace, contract, package, snapshot, writers_paused))


@upgrade_app.command('rehearse')
@command_errors
def upgrade_rehearse(snapshot: Path = typer.Option(...), scratch_url: str = typer.Option(...),
                     scratch_user: str = typer.Option(...), side_effects_isolated: bool = typer.Option(False)):
    """Restore backup to an EMPTY baobab_rehearsal_* DB, run candidate, and prove old data survives."""
    import os
    from baobab_cli.services.upgrade_safety import rehearse
    password = os.environ.get('BAOBAB_UPGRADE_SCRATCH_PASSWORD')
    if password is None: password = typer.prompt('Scratch DB password', hide_input=True)
    workspace = release.runtime_workspace(Path(json.loads((snapshot / 'upgrade.json').read_text())['source_root']))
    with workspace_operation(workspace):
        console.print(rehearse(snapshot.resolve(), scratch_url, scratch_user, password, side_effects_isolated))


@upgrade_app.command('apply')
@command_errors
def upgrade_apply(target: Path = typer.Option(...), snapshot: Path = typer.Option(...),
                  writers_paused: bool = typer.Option(False)):
    """Apply only rehearsed candidates; verify through private loopback and keep maintenance active."""
    from baobab_cli.services.upgrade_safety import apply
    workspace = release.runtime_workspace(target)
    with workspace_operation(workspace): console.print(apply(workspace, snapshot.resolve(), writers_paused))


@upgrade_app.command('accept')
@command_errors
def upgrade_accept(target: Path = typer.Option(...), snapshot: Path = typer.Option(...),
                   writers_paused: bool = typer.Option(False)):
    """Recheck data/artifacts and clear maintenance only for a verified upgrade."""
    from baobab_cli.services.upgrade_safety import accept
    workspace = release.runtime_workspace(target)
    with workspace_operation(workspace): console.print(accept(workspace, snapshot.resolve(), writers_paused))


@upgrade_app.command('restore')
@command_errors
def upgrade_restore(snapshot: Path = typer.Option(...), target: Path = typer.Option(...),
                    recovery_url: str = typer.Option(...), recovery_user: str = typer.Option(...)):
    """Restore matched old runtime into a NEW path and EMPTY baobab_recovery_* DB; never overwrite live data."""
    import os
    from baobab_cli.services.upgrade_safety import restore
    password = os.environ.get('BAOBAB_UPGRADE_RECOVERY_PASSWORD')
    if password is None: password = typer.prompt('Recovery DB password', hide_input=True)
    console.print(restore(snapshot.resolve(), target, recovery_url, recovery_user, password))
