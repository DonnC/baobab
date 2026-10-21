"""Short everyday commands for source workspaces and compiled runtimes."""
from pathlib import Path
import typer
from rich.console import Console
from baobab_cli.commands.release import command_errors
from baobab_cli.services import operator
from baobab_cli.services.workspace import find_root, resolve_workspace
from baobab_cli.services.local_runtime import start_local, stop_local, local_status, load_state
from baobab_cli.services.operation_lock import workspace_operation

app = typer.Typer(help='Configure runtime process ownership and saved defaults.')
console = Console()


@app.command('configure')
@command_errors
def configure(target: Path | None = typer.Option(None), port: int | None = typer.Option(None, min=1024, max=65535),
              manager: str | None = typer.Option(None), service: str | None = typer.Option(None),
              context_path: str | None = typer.Option(None, help='URL mount, e.g. /baobab; empty for root.'),
              service_sudo: bool | None = typer.Option(None, help='Use installer-scoped non-interactive service authorization.')):
    """Persist port and process manager; configure systemd explicitly before use."""
    workspace = operator.runtime(target)
    with workspace_operation(workspace):
        previous = operator.settings(workspace)
        changes = {key: value for key, value in {'port': port, 'manager': manager, 'service': service, 'context_path': context_path, 'service_sudo': service_sudo}.items() if value is not None}
        if any(previous[key] != value for key, value in changes.items()):
            if load_state(workspace, 'engine'): raise ValueError('Stop the tracked CLI engine before changing manager.')
            if previous['manager'] == 'systemd' and operator.systemctl(workspace, previous, 'is-active') != 'inactive':
                raise ValueError('Stop systemd before changing manager.')
        candidate = operator.validate_settings(previous | changes)
        if candidate['manager'] == 'systemd': operator.systemctl(workspace, candidate, 'is-active')
        console.print(operator.save_settings(workspace, changes))


def operate(action, target, port=None):
    _, production = find_root(target)
    workspace = operator.runtime(target) if production else resolve_workspace(target)
    with workspace_operation(workspace):
        if production: console.print(operator.lifecycle(workspace, action, port))
        else:
            if port is not None: raise ValueError('Development uses its configured 8080/4200 ports; --port is runtime-only.')
            if action in ('stop', 'restart'): stop_local(workspace)
            if action in ('start', 'restart'): start_local(workspace, no_setup=False, skip_tests=False, timeout=300)
            console.print(f'Development stack: {action}')


def register(root):
    root.add_typer(app, name='runtime')

    @root.command()
    @command_errors
    def start(target: Path | None = typer.Option(None), port: int | None = typer.Option(None, min=1024, max=65535)):
        """Start the current runtime, or prepare/start the development stack."""
        operate('start', target, port)

    @root.command()
    @command_errors
    def stop(target: Path | None = typer.Option(None)):
        """Stop the current runtime using its configured process owner."""
        operate('stop', target)

    @root.command()
    @command_errors
    def restart(target: Path | None = typer.Option(None), port: int | None = typer.Option(None, min=1024, max=65535)):
        """Restart to apply external configuration changes."""
        operate('restart', target, port)

    @root.command()
    @command_errors
    def status(target: Path | None = typer.Option(None)):
        """Show process ownership, readiness and runtime defaults."""
        _, production = find_root(target)
        if production:
            result = operator.status(operator.runtime(target))
            console.print(f'Baobab: {result["owner_state"]}\nReadiness: {result["readiness"]}\n'
                          f'URL: http://127.0.0.1:{result["port"]}{result["context_path"]}\nManager: {result["manager"]}\n'
                          f'Artifacts: {result["checksums"]}\nRuntime: {result["runtime"]}', markup=False)
        else: console.print(local_status(resolve_workspace(target)))

    @root.command()
    @command_errors
    def logs(target: Path | None = typer.Option(None), lines: int = typer.Option(100, min=1, max=10000)):
        """Show recent runtime logs (journal for systemd-owned services)."""
        _, production = find_root(target)
        if production: console.print(operator.logs(operator.runtime(target), lines), markup=False)
        else:
            from collections import deque
            workspace = resolve_workspace(target)
            for name in ('engine', 'desk'):
                path = workspace.config_dir / f'logs/{name}.out.log'
                if path.exists():
                    with path.open(encoding='utf-8', errors='replace') as stream:
                        console.print(f'{name}:\n' + ''.join(deque(stream, maxlen=lines)), markup=False)
