import json
from pathlib import Path

import typer
from rich.console import Console
from rich.table import Table

from baobab_cli.interaction import confirm, prompt
from baobab_cli.errors import fail
from baobab_cli.services.app_manifest import discover_apps
from baobab_cli.services.app_install import delete_app, install_app_from_git, install_app_from_path, is_git_url, uninstall_app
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
    rpa: str | None = typer.Option(None, help="Native automation template: java. Standalone bots use baobab rpa create."),
    depends_on: list[str] = typer.Option(
        [], "--depends-on", help="App this app calls into (repeatable). Must already be in baobab-apps."),
) -> None:
    workspace = resolve_workspace()
    if rpa not in (None, 'java'):
        raise fail('--rpa is java for a native app. Use baobab rpa create for standalone bots.')
    name = name or prompt("App name", option="--name")
    description = description or prompt("App description", option="--description")
    default_module_path = "com.baobab." + package_segment(slugify(name))
    module_path = module_path or prompt("Java dotted module path", default=default_module_path)
    notes = notes if notes is not None else prompt("General notes", default="", show_default=False)
    label = label if label is not None else prompt("App label", default=name)
    try:
        scaffolded = scaffold_app(
            workspace,
            name=name,
            description=description,
            module_path=module_path,
            notes=notes,
            label=label,
            depends_on=depends_on,
            rpa=rpa,
        )
    except ValueError as error:
        raise fail(str(error)) from error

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
    rehearsal_db_url: str | None = typer.Option(None, help='PostgreSQL: an empty baobab_rehearsal_* database. Omit to have '
                                                         'one created when the runtime role may create databases.'),
    rehearsal_db_user: str | None = typer.Option(None, help='PostgreSQL: user for --rehearsal-db-url.'),
    side_effects_isolated: bool = typer.Option(False, '--side-effects-isolated'),
    branch: str | None = typer.Option(None, '--branch', help='Git URLs only: branch or tag to clone.'),
    rehearsal: bool = typer.Option(True, '--rehearsal/--no-rehearsal',
                                   help='Server: rehearse on a copy of the database first. The backup and checks still run without it.'),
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
            password = prompt('Empty rehearsal database password', hide_input=True) if rehearsal_db_url else None
            snapshot = managed_apps.install_new(workspace, Path(source).expanduser().resolve(), restart=restart,
                writers_paused=writers_paused, rehearsal_url=rehearsal_db_url,
                rehearsal_user=rehearsal_db_user, rehearsal_password=password, side_effects_isolated=side_effects_isolated,
                rehearse=rehearsal)
            note = '' if rehearsal else ' (not rehearsed on a copy, as requested)'
            console.print(f'App installed through the managed workflow{note}. Matched backup and evidence: {snapshot}')
        return
    workspace = resolve_workspace(target)
    if is_git_url(source):
        installed = install_app_from_git(workspace, source, branch)
    else:
        installed = install_app_from_path(workspace, source)
    if build:
        from baobab_cli.services.portals import build_app_portals
        # Portals first: the server refuses to start an app whose portal has no built index.html.
        build_app_portals(workspace, installed.app_id)
        build_modules(workspace, [f"baobab-apps/{installed.artifact_id}"])
    console.print(
        "[green]Installed app[/green]\n"
        f"App: {installed.app_id}\n"
        f"Artifact: {installed.artifact_id}\n"
        f"Location: {installed.module_dir}"
    )


@app.command("update")
@command_errors
def update_app(
    package: Path,
    target: Path | None = typer.Option(None),
    restart: bool = typer.Option(True, '--restart/--no-restart'),
    writers_paused: bool = typer.Option(False, '--writers-paused'),
    rehearsal_db_url: str | None = typer.Option(None, help='PostgreSQL: an empty baobab_rehearsal_* database. Omit to have '
                                                         'one created when the runtime role may create databases.'),
    rehearsal_db_user: str | None = typer.Option(None, help='PostgreSQL: user for --rehearsal-db-url.'),
    side_effects_isolated: bool = typer.Option(False, '--side-effects-isolated'),
) -> None:
    """Server: replace an installed app with a newer release ZIP, including its migrations and portals."""
    _, production = find_root(target)
    if not production:
        raise ValueError('In a clone an app is source: pull its changes, then run `baobab up` or use `baobab dev`. '
                         'Migrations apply when the server starts.')
    workspace = operator.runtime(target)
    with workspace_operation(workspace):
        from baobab_cli.services import managed_apps
        password = prompt('Empty rehearsal database password', hide_input=True) if rehearsal_db_url else None
        snapshot = managed_apps.update_app(workspace, package.expanduser().resolve(), restart=restart,
            writers_paused=writers_paused, rehearsal_url=rehearsal_db_url, rehearsal_user=rehearsal_db_user,
            rehearsal_password=password, side_effects_isolated=side_effects_isolated)
        console.print(f'App updated through the managed workflow. Matched backup and evidence: {snapshot}')


REMOVES = "its tables, records, migration history and files"


def _confirm_removal(name: str, backup: bool, also: str = "") -> None:
    import sys
    safety = "A backup is taken first." if backup else "No backup will be taken, so this cannot be undone."
    question = f"Uninstall {name}{also} and permanently remove {REMOVES}? {safety}"
    if not sys.stdin.isatty():
        raise ValueError(f"{question} No terminal is attached to confirm, so pass --force.")
    if not confirm(question):
        raise typer.Abort()


def _remove_locally(name: str, backup: bool, delete_source: bool) -> None:
    """A clone: stop check, dependants, backup, purge, then state (and source when deleting)."""
    from baobab_cli.services import app_purge
    from baobab_cli.services.app_install import find_app_manifest, require_no_dependents
    from baobab_cli.services.local_runtime import load_state
    workspace = resolve_workspace()
    if load_state(workspace, "engine"):
        raise ValueError("Stop Baobab first with `baobab down`; an app's data is removed while nothing is using it.")
    manifest = find_app_manifest(workspace, name)
    require_no_dependents(workspace, manifest)
    module = manifest.manifest_path.parents[3]
    if delete_source:
        from baobab_cli.services.app_install import require_no_unpushed_work
        require_no_unpushed_work(module)  # Refuse before removing any data.
    backup_line = "Backup: skipped (--no-backup)"
    if backup:
        backup_line = f"Backup: {backup_snapshot(workspace, build_database_config(workspace, None, None, None)).output_file}"
    report = app_purge.purge(workspace, module, json.loads(manifest.manifest_path.read_text(encoding="utf-8")))
    if delete_source:
        delete_app(workspace, name)
    else:
        uninstall_app(workspace, name)
    console.print(
        f"[yellow]{'Deleted' if delete_source else 'Uninstalled'} app[/yellow]\n"
        f"App: {manifest.app_id}\n"
        f"Removed: {app_purge.summary(report)}\n"
        f"{backup_line}\n"
        + ("Source folder removed." if delete_source else f"Source kept in {module}; `baobab app install {module}` starts it clean.")
    )


@app.command("uninstall")
@command_errors
def uninstall_app_command(
    name: str,
    backup: bool = typer.Option(True, "--backup/--no-backup", help="Back up the database first (recommended)."),
    force: bool = typer.Option(False, "--force", help="Do not ask for confirmation."),
    target: Path | None = typer.Option(None),
) -> None:
    """Uninstall an app and remove all of its data, so installing it again starts clean. Its source or release stays."""
    if not force:
        _confirm_removal(name, backup)
    _, production = find_root(target)
    if production:
        from baobab_cli.services.managed_apps import deactivate
        workspace = operator.runtime(target)
        with workspace_operation(workspace):
            output = deactivate(workspace, name, backup=backup)
            console.print(f"App uninstalled and its data removed. Backup: {output or 'skipped (--no-backup)'}")
        return
    _remove_locally(name, backup, delete_source=False)


@app.command("delete")
@command_errors
def delete_app_command(
    name: str,
    force: bool = typer.Option(False, "--force", help="Do not ask for confirmation."),
    backup: bool = typer.Option(True, "--backup/--no-backup", help="Back up the database first (recommended)."),
    target: Path | None = typer.Option(None),
) -> None:
    """Uninstall an app, remove all of its data, and remove its folder too."""
    if not force:
        _confirm_removal(name, backup, " and its folder")
    _, production = find_root(target)
    if production:
        from baobab_cli.services.managed_apps import deactivate
        workspace = operator.runtime(target)
        with workspace_operation(workspace):
            output = deactivate(workspace, name, remove=True, backup=backup)
            console.print(f"App deleted and its data removed. {'Its files are archived in the backup: ' + str(output) if output else 'No backup was taken.'}")
        return
    _remove_locally(name, backup, delete_source=True)


@app.command('enable')
@command_errors
def enable_app_command(name: str, target: Path | None = typer.Option(None)) -> None:
    from baobab_cli.services.managed_apps import enable
    workspace = operator.runtime(target)
    with workspace_operation(workspace):
        console.print(f'Existing verified app re-enabled; start the runtime explicitly. Backup: {enable(workspace, name)}')
