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
from baobab_cli.services.app_scaffold import git_config, package_segment, scaffold_app, slugify
from baobab_cli.commands.backup import build_database_config
from baobab_cli.services.backup_service import backup_snapshot
from baobab_cli.services.workspace import resolve_workspace, find_root
from baobab_cli.services import operator
from baobab_cli.services.operation_lock import workspace_operation
from baobab_cli.commands.release import command_errors

app = typer.Typer(help="Manage Baobab apps in the current workspace.")
console = Console()
# `up` builds an app that was never built and restarts the backend when the installed apps changed.
LOAD_HINT = "Load it with `baobab up --no-setup`, also while Baobab runs; `baobab dev` loads it by itself."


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


def ask_default(question: str, default: str, option: str) -> str:
    return prompt(question, default=default, option=option) if default else prompt(question, option=option)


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
    author: str | None = typer.Option(None, help="Who owns the app. Default: your git user.name."),
    email: str | None = typer.Option(None, help="The author's email. Default: your git user.email."),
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
    author = author or ask_default("Author", git_config("user.name"), "--author")
    email = email or ask_default("Author email", git_config("user.email"), "--email")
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
            author=author,
            author_email=email,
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
        f"{LOAD_HINT}\n"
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
    sample_data: bool | None = typer.Option(None, '--sample-data/--no-sample-data',
                                            help='Clone: load the sample records the app ships. Asked when omitted.'),
) -> None:
    """Install an app from a git URL (cloned into baobab-apps), a local folder, or a compiled release ZIP."""
    _, production = find_root(target)
    if production and sample_data:
        raise ValueError('On a server, install the app first, then add its sample records with `baobab app sample-data <app>`.')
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
    _finish_local_install(workspace, installed, build, sample_data)
    console.print(LOAD_HINT)


def _finish_local_install(workspace, installed, build: bool, sample_data: bool | None) -> None:
    """A clone: build the app and its portals, then offer its sample records."""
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
    from baobab_cli.services.sample_data import set_sample_data, ships_sample_data
    if ships_sample_data(installed.module_dir):
        wanted = sample_data if sample_data is not None else confirm(
            'Load the sample records this app ships, so it opens with data to explore?', default=True)
        set_sample_data(workspace, installed.app_id, wanted)
        if wanted:
            console.print('Its sample records load with it.')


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


def _remove_locally(name: str, backup: bool, delete_source: bool, files: bool = True) -> None:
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
        backup_line = f"Backup: {backup_snapshot(workspace, build_database_config(workspace, None, None, None), include_files=files).output_file}"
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
    backup: bool = typer.Option(True, "--backup/--no-backup", help="Back up the database and uploaded files first (recommended)."),
    files: bool = typer.Option(True, "--files/--no-files", help="Clone: include uploaded files in that backup. Server backups always do."),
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
    _remove_locally(name, backup, delete_source=False, files=files)


@app.command("delete")
@command_errors
def delete_app_command(
    name: str,
    force: bool = typer.Option(False, "--force", help="Do not ask for confirmation."),
    backup: bool = typer.Option(True, "--backup/--no-backup", help="Back up the database and uploaded files first (recommended)."),
    files: bool = typer.Option(True, "--files/--no-files", help="Clone: include uploaded files in that backup. Server backups always do."),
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
    _remove_locally(name, backup, delete_source=True, files=files)


@app.command('enable')
@command_errors
def enable_app_command(name: str, target: Path | None = typer.Option(None),
                       build: bool = typer.Option(True, "--build/--no-build", help="Clone: build the app.")) -> None:
    """Turn an app on again. In a clone, this installs an app already in baobab-apps, like `app install <folder>`."""
    _, production = find_root(target)
    if not production:
        workspace = resolve_workspace(target)
        module = _local_app_folder(workspace, name)
        from baobab_cli.services.installed_apps_state import load_installed_apps_state
        if any(name in (app.app_id, app.artifact_id) and app.installed and app.enabled for app in load_installed_apps_state(workspace).apps):
            raise ValueError(f"App {name} is already enabled.")
        _finish_local_install(workspace, install_app_from_path(workspace, str(module)), build, None)
        console.print(LOAD_HINT)
        return
    from baobab_cli.services.managed_apps import enable
    workspace = operator.runtime(target)
    with workspace_operation(workspace):
        console.print(f'Existing verified app re-enabled; start the runtime explicitly. Backup: {enable(workspace, name)}')


def _local_app_folder(workspace, name: str) -> Path:
    """The folder in baobab-apps for an app id or artifact folder name."""
    from baobab_cli.services.installed_apps_state import load_installed_apps_state
    entry = next((app for app in load_installed_apps_state(workspace).apps if name in (app.app_id, app.artifact_id)), None)
    folder = workspace.apps_dir / (entry.artifact_id if entry else name)
    if not (folder / "src/main/resources/baobab-app.json").is_file():
        raise ValueError(f"App {name} is not in {workspace.apps_dir}. Install it with `baobab app install <git-url or folder>`.")
    return folder


@app.command('sample-data')
@command_errors
def sample_data_command(
    name: str,
    target: Path | None = typer.Option(None),
    yes: bool = typer.Option(False, '--yes', help='Do not ask for confirmation.'),
) -> None:
    """Add the sample records an app ships, once per workspace, at the next start."""
    from baobab_cli.services.sample_data import set_sample_data
    _, production = find_root(target)
    workspace = operator.runtime(target) if production else resolve_workspace(target)
    where = 'every workspace on this server' if production else 'this clone'
    if not yes and not confirm(f'Add the sample records of {name} to {where}? They are ordinary records '
                               'that people can edit; uninstalling the app removes them.', default=not production):
        console.print('Nothing changed.')
        return
    with workspace_operation(workspace):
        set_sample_data(workspace, name, True)
    restart = '`baobab restart`' if production else '`baobab up --no-setup`'
    console.print(f'Sample records for {name} load at the next start ({restart}). A workspace that already has them '
                  'does not get them twice.')


@app.command('export-data')
@command_errors
def export_data_command(
    name: str,
    document: list[str] = typer.Option([], '--document', '-d', help="A document to export; repeat it. Default: all the app's documents."),
    kind: str = typer.Option('sample', '--kind', help='sample (loaded when asked for) or seed (every workspace gets it).'),
    relative_dates: bool | None = typer.Option(None, '--relative-dates/--fixed-dates',
                                               help='Write dates as days from today. Default: on for sample, off for seed.'),
    comments: bool | None = typer.Option(None, '--comments/--no-comments', help='Include comments. Default: on for sample.'),
    backend: str = typer.Option('http://127.0.0.1:8080', help='The running Baobab to read from.'),
    tenant: str = typer.Option('default'),
    username: str = typer.Option('developer@baobab.local'),
    output: Path | None = typer.Option(None, help="Default: the app's baobab/data/<kind>/<app>.json."),
    force: bool = typer.Option(False, '--force', help='Replace an existing file.'),
    target: Path | None = typer.Option(None),
) -> None:
    """Write records from a running Baobab as the app's seed or sample data, ready to ship with the app."""
    import os
    from baobab_cli.services.app_data_export import ApiClient, export_app_data, read_app_metadata
    from baobab_cli.services.installed_apps_state import load_installed_apps_state
    if kind not in ('sample', 'seed'):
        raise ValueError('--kind is sample or seed.')
    workspace = resolve_workspace(target)
    entry = next((app for app in load_installed_apps_state(workspace).apps if app.app_id == name), None)
    if entry is None:
        raise ValueError(f'App {name} is not in this clone.')
    module = workspace.apps_dir / entry.artifact_id
    metadata = read_app_metadata(module)
    documents = document or [doc for doc, meta in metadata.items() if not meta.is_child]
    destination = output or module / 'src/main/resources/baobab/data' / kind / f'{name}.json'
    if destination.exists() and not force:
        raise ValueError(f'{destination} exists; pass --force to replace it.')
    password = os.environ.get('BAOBAB_PASSWORD') or prompt(f'Password for {username}', hide_input=True,
                                                            option='BAOBAB_PASSWORD')
    client = ApiClient(backend, tenant)
    client.login(username, password)
    try:
        data, report = export_app_data(client, metadata, documents,
                                       comments=(kind == 'sample') if comments is None else comments,
                                       relative_dates=(kind == 'sample') if relative_dates is None else relative_dates)
    finally:
        client.logout()
    destination.parent.mkdir(parents=True, exist_ok=True)
    destination.write_text(json.dumps(data, indent=2, ensure_ascii=False) + '\n', encoding='utf-8')
    console.print(f'Wrote {report.records} records ({report.comments} comments) and {report.changes} changes to {destination}')
    for link, count in sorted(report.dropped_links.items()):
        console.print(f'[yellow]Left out {count} {link} link(s) to records outside the export.[/yellow]')
    if kind == 'seed':
        console.print('Every seed record keeps its key: edit values freely, but keep keys stable so upgrades know what each workspace has.')
