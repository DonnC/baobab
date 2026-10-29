from pathlib import Path

import typer
from rich.console import Console
from rich.table import Table

from baobab_cli.services.app_manifest import discover_apps
from baobab_cli.services.app_install import (delete_app, install_app_from_git, install_app_from_path, is_git_url,
                                             package_app, uninstall_app)
from baobab_cli.services.maven import build_modules
from baobab_cli.services.app_scaffold import package_segment, scaffold_app, slugify
from baobab_cli.commands.backup import build_database_config
from baobab_cli.services.backup_service import backup_snapshot
from baobab_cli.services.workspace import resolve_workspace, find_root
from baobab_cli.services import operator
from baobab_cli.services.operation_lock import workspace_operation
from baobab_cli.commands.release import command_errors

app = typer.Typer(help="Manage Baobab apps in the current workspace.")
console = Console()


@app.command("list")
@command_errors
def list_apps(target: Path | None = typer.Option(None)) -> None:
    _, production = find_root(target)
    if production:
        workspace = operator.runtime(target)
        console.print_json((workspace.config_dir / 'installed-apps.json').read_text(encoding='utf-8'))
        return
    workspace = resolve_workspace(target)
    manifests = discover_apps(workspace)

    table = Table(title="Baobab Apps")
    table.add_column("App")
    table.add_column("Label")
    table.add_column("Artifact")
    table.add_column("Version")
    table.add_column("Enabled")
    table.add_column("Installed")
    table.add_column("Depends on")

    for manifest in manifests:
        table.add_row(
            manifest.app_name,
            manifest.app_label,
            manifest.artifact_id,
            manifest.version,
            "yes" if manifest.enabled else "no",
            "yes" if manifest.installed else "no",
            ", ".join(d for d in manifest.dependencies if d not in ("baobab-core", "baobab-server")) or "-",
        )

    console.print(table)


@app.command("create")
def create_app(
    name: str | None = None,
    description: str | None = None,
    module_path: str | None = None,
    notes: str | None = None,
    label: str | None = None,
    depends_on: list[str] = typer.Option(
        [], "--depends-on", help="App this app calls into (repeatable). Must already be in baobab-apps."),
) -> None:
    workspace = resolve_workspace()
    name = name or typer.prompt("App name")
    description = description or typer.prompt("App description")
    default_module_path = "com.baobab." + package_segment(slugify(name))
    module_path = module_path or typer.prompt("Java dotted module path", default=default_module_path)
    notes = notes if notes is not None else typer.prompt("General notes", default="", show_default=False)
    label = label if label is not None else typer.prompt("App label", default=name)
    try:
        scaffolded = scaffold_app(
            workspace,
            name=name,
            description=description,
            module_path=module_path,
            notes=notes,
            label=label,
            depends_on=depends_on,
        )
    except ValueError as error:
        raise typer.BadParameter(str(error)) from error

    console.print(
        "[green]Scaffolded app[/green] "
        f"{scaffolded.artifact_id} at {scaffolded.module_dir}"
    )
    console.print(
        f"Package: {scaffolded.package_name}\n"
        f"Next step: add metadata under "
        f"{scaffolded.module_dir / 'src/main/resources/baobab/metadata'}\n"
        "The app is its own git repository. Push it to your remote; others install it with "
        "`baobab app install <git-url>`."
    )


@app.command("install")
@command_errors
def install_app(
    source: str,
    build: bool = typer.Option(
        True,
        "--build/--no-build",
        help="Source workspace only: build the installed module. Compiled runtimes never build sources.",
    ),
    target: Path | None = typer.Option(None),
    restart: bool = typer.Option(True, '--restart/--no-restart'),
    writers_paused: bool = typer.Option(False, '--writers-paused'),
    rehearsal_db_url: str | None = typer.Option(None),
    rehearsal_db_user: str | None = typer.Option(None),
    side_effects_isolated: bool = typer.Option(False, '--side-effects-isolated'),
    branch: str | None = typer.Option(None, '--branch', help='Git URLs only: branch or tag to clone.'),
) -> None:
    """Install an app from a git URL (cloned into baobab-apps), a local folder, or a compiled release ZIP."""
    _, production = find_root(target)
    if production and is_git_url(source):
        raise ValueError('Servers install compiled releases. Build one in your clone with `baobab release app <app>`, '
                         'then run `baobab app install <release.zip>` here.')
    if production:
        workspace = operator.runtime(target)
        with workspace_operation(workspace):
            from baobab_cli.services import managed_apps
            password = typer.prompt('Empty rehearsal database password', hide_input=True) if rehearsal_db_url else None
            snapshot = managed_apps.install_new(workspace, Path(source).expanduser().resolve(), restart=restart,
                writers_paused=writers_paused, rehearsal_url=rehearsal_db_url,
                rehearsal_user=rehearsal_db_user, rehearsal_password=password, side_effects_isolated=side_effects_isolated)
            console.print(f'App installed through the managed workflow. Matched backup and evidence: {snapshot}')
        return
    workspace = resolve_workspace(target)
    if is_git_url(source):
        installed = install_app_from_git(workspace, source, branch)
    else:
        installed = install_app_from_path(workspace, source)
    if build:
        build_modules(workspace, [f"baobab-apps/{installed.artifact_id}"])
    console.print(
        "[green]Installed app[/green]\n"
        f"App: {installed.app_id}\n"
        f"Artifact: {installed.artifact_id}\n"
        f"Location: {installed.module_dir}"
    )


@app.command("package")
def package_app_command(name: str, output: str | None = None) -> None:
    workspace = resolve_workspace()
    packaged = package_app(workspace, name, Path(output).expanduser() if output else None)
    console.print(
        "[green]Packaged app[/green]\n"
        f"App: {packaged.app_id}\n"
        f"Artifact: {packaged.artifact_id}\n"
        f"Archive: {packaged.output_file}"
    )


@app.command("uninstall")
@command_errors
def uninstall_app_command(name: str, target: Path | None = typer.Option(None)) -> None:
    _, production = find_root(target)
    if production:
        from baobab_cli.services.managed_apps import deactivate
        workspace = operator.runtime(target)
        with workspace_operation(workspace):
            console.print(f'App deactivated; database rows and artifacts retained. Backup: {deactivate(workspace, name)}')
        return
    workspace = resolve_workspace()
    manifest = uninstall_app(workspace, name)
    console.print(
        "[yellow]Uninstalled app[/yellow]\n"
        f"App: {manifest.app_id}\n"
        f"Artifact: {manifest.artifact_id}\n"
        "Mode: state-only uninstall (source files retained)"
    )


@app.command("delete")
@command_errors
def delete_app_command(
    name: str,
    force: bool = typer.Option(False, "--force", help="Skip the confirmation prompt."),
    backup: bool = typer.Option(
        True,
        "--backup/--no-backup",
        help="Create a full system backup before deleting the app.",
    ),
    target: Path | None = typer.Option(None),
) -> None:
    _, production = find_root(target)
    if production:
        if not backup: raise ValueError('Packaged app removal always requires a matched backup.')
        if not force and not typer.confirm(f'Archive installed app {name}? Database rows will remain.'):
            raise typer.Abort()
        from baobab_cli.services.managed_apps import deactivate
        workspace = operator.runtime(target)
        with workspace_operation(workspace):
            console.print(f'App artifacts archived; database rows retained. Backup: {deactivate(workspace, name, remove=True)}')
        return
    workspace = resolve_workspace()
    if not force and not typer.confirm(f"Delete app {name} from this workspace?"):
        raise typer.Abort()

    backup_result = None
    if backup:
        db_config = build_database_config(workspace, None, None, None)
        backup_result = backup_snapshot(workspace, db_config)
    manifest = delete_app(workspace, name)
    backup_line = f"Backup: {backup_result.output_file}\n" if backup_result else "Backup: skipped\n"
    console.print(
        "[yellow]Deleted app[/yellow]\n"
        f"App: {manifest.app_id}\n"
        f"Artifact: {manifest.artifact_id}\n"
        f"{backup_line}"
        "Mode: hard delete (files removed, install state removed)"
    )


@app.command('backup')
@command_errors
def backup_app_command(name: str, target: Path | None = typer.Option(None)) -> None:
    from baobab_cli.services.managed_apps import app_entry, backup_runtime
    workspace = operator.runtime(target)
    app_entry(workspace, name)
    with workspace_operation(workspace):
        snapshot = backup_runtime(workspace)
    console.print(f'Matched runtime/database/files backup: {snapshot}. Not an isolated app-row export.')


@app.command('enable')
@command_errors
def enable_app_command(name: str, target: Path | None = typer.Option(None)) -> None:
    from baobab_cli.services.managed_apps import enable
    workspace = operator.runtime(target)
    with workspace_operation(workspace):
        console.print(f'Existing verified app re-enabled; start the runtime explicitly. Backup: {enable(workspace, name)}')


@app.command('restore')
@command_errors
def restore_app_snapshot(snapshot: Path, target: Path = typer.Option(...), recovery_db_url: str | None = typer.Option(None), recovery_db_user: str | None = typer.Option(None)) -> None:
    from baobab_cli.services.managed_apps import restore_snapshot
    password = typer.prompt('Recovery database password', hide_input=True) if recovery_db_url else None
    restored = restore_snapshot(snapshot, target, recovery_db_url, recovery_db_user, password)
    console.print(f'Matched recovery restored and verified, left stopped: {restored}. Original runtime/database were not overwritten.')
