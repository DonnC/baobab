"""Release packages: build in a clone, then set up, verify and upgrade packaged runtimes."""
from pathlib import Path
import subprocess
import sys
import functools
import zipfile
import json
import typer
from rich.console import Console
from baobab_cli.interaction import prompt
from baobab_cli.errors import fail
from baobab_cli.services.workspace import resolve_workspace
from baobab_cli.services.operation_lock import workspace_operation
from baobab_cli.services import release

app = typer.Typer(help='Build release packages in a clone; set up, verify and upgrade packaged runtimes.')
console = Console()
upgrade_app = typer.Typer(help='Guarded additive PostgreSQL upgrades with matched restore/rehearsal evidence.')
app.add_typer(upgrade_app, name='upgrade')


def command_errors(function):
    @functools.wraps(function)
    def wrapped(*args, **kwargs):
        try:
            return function(*args, **kwargs)
        except (ValueError, OSError, zipfile.BadZipFile, subprocess.CalledProcessError) as error:
            raise fail(str(error)) from None
        except (KeyError, TypeError, AttributeError):
            raise fail('Invalid release/configuration/snapshot structure; diagnostics redacted.') from None
    return wrapped


@app.command('cli')
@command_errors
def build_cli(output: Path = typer.Option(..., help='Directory for the installable CLI wheel.')):
    """Clone: build the CLI as a wheel for servers, which do not need a clone."""
    workspace = resolve_workspace()
    output = output.expanduser().resolve(); output.mkdir(parents=True, exist_ok=True)
    with workspace_operation(workspace):
        subprocess.run([sys.executable, '-m', 'pip', 'wheel', '--no-deps', '--wheel-dir', str(output),
                        str(workspace.root / 'baobab-cli')], check=True)
    console.print(f'Install the CLI wheel on the production host: {output}')


@app.command('bundle')
@command_errors
def build_bundle(output: Path = typer.Option(Path('dist'), help='Folder for baobab-install.sh.'),
                 build: bool = typer.Option(True, '--build/--no-build', help='Rebuild the server and Desk first.'),
                 contract: Path | None = typer.Option(None, help='Reviewed upgrade contract to include.')):
    """Clone: build baobab-install.sh, the one file a Linux server needs for its first deployment."""
    from baobab_cli.services.linux_bundle import build_installer
    workspace = resolve_workspace()
    with workspace_operation(workspace):
        installer = build_installer(workspace, output, build=build, contract=contract)
    console.print('Copy this one file to the server and run `sudo bash baobab-install.sh`:', markup=False)
    console.print(f'  {installer}', markup=False, highlight=False, soft_wrap=True)


@app.command('import')
@command_errors
def import_bundle(installer: Path):
    """Server: take a newer baobab-install.sh. New sites use it, and every site's CLI is updated from it. Run with sudo."""
    from baobab_cli.services import linux_bundle
    from baobab_cli.commands.site import load_sites, SYSTEM_REGISTRY
    if not linux_bundle.is_root():
        raise ValueError("Importing a release updates every site's CLI: run it with sudo.")
    bundle = linux_bundle.import_release(installer.expanduser().resolve())
    updated = linux_bundle.update_site_clis(linux_bundle.SYSTEM_RELEASE, load_sites([SYSTEM_REGISTRY]))
    console.print(f"Release imported: framework {bundle.get('framework')}, CLI {bundle.get('cli')}.", markup=False)
    console.print(f"CLI updated for: {', '.join(updated) or 'no sites'}.", markup=False)
    console.print('To move a site to this framework release, follow the guarded upgrade in docs/updates.md.', markup=False)


@app.command('app')
@command_errors
def build_app(name: str, output: Path = typer.Option(..., help='A .zip file, or a folder to put the named release in.'),
              build: bool = typer.Option(True, '--build/--no-build')):
    """Clone: test and compile an app and its portals into a release ZIP."""
    workspace = resolve_workspace()
    with workspace_operation(workspace):
        console.print(release.package_compiled_app(workspace, name, output, build=build))


@app.command('server')
@command_errors
def build_server(output: Path = typer.Option(..., help='A .zip file, or a folder to put the named release in.'),
                 build: bool = typer.Option(True, '--build/--no-build')):
    """Clone: compile the framework server and Desk into a release ZIP."""
    workspace = resolve_workspace()
    with workspace_operation(workspace): console.print(release.package_server(workspace, output, build=build))


@app.command('setup')
@command_errors
def setup(package: Path, target: Path = typer.Option(...),
          app_packages: list[Path] = typer.Option([], '--app', help='App release ZIP to include. Repeat for more. New runtimes only.'),
          launch_file: Path = typer.Option(None, help='Write the Java arguments that start this runtime (used by the container image).')):
    """Runtime: create a new packaged runtime from a server release ZIP (used by the Linux installer and the container image)."""
    release.read_bundle(package, 'server')
    if (target.expanduser().resolve() / 'runtime/server.jar').exists():
        from baobab_cli.services.upgrade_safety import require_mutation_allowed
        require_mutation_allowed(release.runtime_workspace(target))
        if app_packages: raise ValueError('--app is for a new runtime. Use baobab app install on an existing one.')
    workspace = release.runtime_workspace(target, create=True)
    with workspace_operation(workspace):
        release.setup_runtime(package, target)
        release.include_apps(workspace, app_packages)
        if launch_file: release.write_launch_file(workspace, launch_file)
    console.print(f'Compiled runtime installed: {workspace.root}. Configure .baobab/production.properties before start.')


@app.command('verify')
@command_errors
def verify(target: Path = typer.Option(...),
           portal: str = typer.Option(..., help='Portal whose e2e script to run, as APP/PORTAL, such as task/operations.'),
           context_path: str = typer.Option('', help='Verify a URL mount such as /baobab.')):
    """Test deployed JARs/portals with a separate database, never production records."""
    from baobab_cli.services.portal_e2e import run_portal_e2e
    owner, _, name = portal.partition('/')
    if not owner or not name: raise ValueError('Name the portal as APP/PORTAL.')
    runtime = release.runtime_workspace(target)
    release.validate_runtime(runtime)
    workspace = resolve_workspace()
    with workspace_operation(runtime):
        console.print(run_portal_e2e(workspace, owner, name, runtime=runtime, context_path=context_path))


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
                    writers_paused: bool = typer.Option(False, "--writers-paused")):
    """Snapshot a STOPPED PostgreSQL runtime and verify the exact supported upgrade contract."""
    from baobab_cli.services.upgrade_safety import prepare
    workspace = release.runtime_workspace(target)
    with workspace_operation(workspace):
        console.print(prepare(workspace, contract, package, snapshot, writers_paused))


@upgrade_app.command('rehearse')
@command_errors
def upgrade_rehearse(snapshot: Path = typer.Option(...), scratch_url: str = typer.Option(...),
                     scratch_user: str = typer.Option(...), side_effects_isolated: bool = typer.Option(False, "--side-effects-isolated")):
    """Restore backup to an EMPTY baobab_rehearsal_* DB, run candidate, and prove old data survives."""
    import os
    from baobab_cli.services.upgrade_safety import rehearse
    password = os.environ.get('BAOBAB_UPGRADE_SCRATCH_PASSWORD')
    if password is None: password = prompt('Scratch DB password', hide_input=True)
    workspace = release.runtime_workspace(Path(json.loads((snapshot / 'upgrade.json').read_text())['source_root']))
    with workspace_operation(workspace):
        console.print(rehearse(snapshot.resolve(), scratch_url, scratch_user, password, side_effects_isolated))


@upgrade_app.command('apply')
@command_errors
def upgrade_apply(target: Path = typer.Option(...), snapshot: Path = typer.Option(...),
                  writers_paused: bool = typer.Option(False, "--writers-paused")):
    """Apply only rehearsed candidates; verify through private loopback and keep maintenance active."""
    from baobab_cli.services.upgrade_safety import apply
    workspace = release.runtime_workspace(target)
    with workspace_operation(workspace): console.print(apply(workspace, snapshot.resolve(), writers_paused))


@upgrade_app.command('accept')
@command_errors
def upgrade_accept(target: Path = typer.Option(...), snapshot: Path = typer.Option(...),
                   writers_paused: bool = typer.Option(False, "--writers-paused")):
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
    if password is None: password = prompt('Recovery DB password', hide_input=True)
    console.print(restore(snapshot.resolve(), target, recovery_url, recovery_user, password))
