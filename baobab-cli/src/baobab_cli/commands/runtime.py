"""Short everyday commands for source workspaces and compiled runtimes."""
from pathlib import Path
import typer
from rich.console import Console
from baobab_cli.commands.release import command_errors
from baobab_cli.services import operator
from baobab_cli.services.workspace import find_root, resolve_workspace
from baobab_cli.services.local_runtime import local_status, load_state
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
    if not production:
        raise ValueError(f'`baobab {action}` controls a packaged runtime. In a clone, use `baobab up` and `baobab down`.')
    workspace = operator.runtime(target)
    with workspace_operation(workspace):
        console.print(operator.lifecycle(workspace, action, port))


def register(root):
    root.add_typer(app, name='runtime')

    @root.command()
    @command_errors
    def start(target: Path | None = typer.Option(None), port: int | None = typer.Option(None, min=1024, max=65535)):
        """Runtime: start the installed server with its configured process manager."""
        operate('start', target, port)

    @root.command()
    @command_errors
    def stop(target: Path | None = typer.Option(None)):
        """Runtime: stop the installed server."""
        operate('stop', target)

    @root.command()
    @command_errors
    def restart(target: Path | None = typer.Option(None), port: int | None = typer.Option(None, min=1024, max=65535)):
        """Runtime: restart to apply configuration changes."""
        operate('restart', target, port)

    @root.command()
    @command_errors
    def status(target: Path | None = typer.Option(None), port: int | None = typer.Option(None, min=1024, max=65535),
               check: bool = typer.Option(False, '--check', help='Runtime: fail unless ready, then verify Desk, portal '
                                          'and anonymous-API routes without credentials or writes.')):
        """Show what is running, readiness and where to open it."""
        _, production = find_root(target)
        if not production:
            if check or port is not None: raise ValueError('--check and --port apply to packaged runtimes.')
            for name, service in local_status(resolve_workspace(target)).items():
                label = 'API' if name == 'engine' else 'Desk'
                state = 'ready' if service['ready'] else 'not responding' if service['running'] else 'stopped'
                pid = f'  (pid {service["pid"]})' if service['pid'] else ''
                console.print(f'{label:<5}{state:<16}{service["url"]}{pid}', markup=False)
            return
        workspace = operator.runtime(target)
        result = operator.status(workspace, port)
        console.print(f'Baobab: {result["owner_state"]}\nReadiness: {result["readiness"]}\n'
                      f'URL: http://127.0.0.1:{port or result["port"]}{result["context_path"]}\nManager: {result["manager"]}\n'
                      f'Artifacts: {result["checksums"]}\nRuntime: {result["runtime"]}', markup=False)
        if check:
            if result['readiness'] != 'UP': raise ValueError(f'Runtime is not ready (readiness: {result["readiness"]}).')
            console.print({'routes': operator.check_routes(workspace, port)})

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
