from __future__ import annotations

from pathlib import Path

import typer
from rich.console import Console

from baobab_cli.interaction import confirm, prompt
from baobab_cli.services.backup_service import backup_snapshot, restore_snapshot
from baobab_cli.services.database_config import DatabaseConfig, resolve_database_config
from baobab_cli.services.workspace import resolve_workspace, find_root
from baobab_cli.commands.release import command_errors

app = typer.Typer(help="Create database snapshots or matched compiled-runtime recovery snapshots.")
console = Console()


@app.command("create")
@command_errors
def create_backup(
    output: Path | None = None,
    db_url: str | None = None,
    db_username: str | None = None,
    db_password: str | None = None,
    include_files: bool = typer.Option(
        True,
        "--files/--no-files", "--include-files/--no-include-files",
        help="Include uploaded files (.baobab/files). On by default.",
    ),
    target: Path | None = typer.Option(None),
) -> None:
    """Clone: archive the database and uploaded files. Runtime: matched runtime, database, config and files snapshot."""
    _, production = find_root(target)
    if production:
        if any(value is not None for value in (db_url, db_username, db_password, output)):
            raise ValueError('Managed snapshots use runtime configuration and owned output paths; datasource/output overrides are refused.')
        from baobab_cli.services import operator
        from baobab_cli.services.managed_apps import backup_runtime
        from baobab_cli.services.operation_lock import workspace_operation
        workspace = operator.runtime(target)
        with workspace_operation(workspace):
            console.print(f'Matched database/runtime/config/files snapshot: {backup_runtime(workspace)}')
        return
    workspace = resolve_workspace()
    db_config = build_database_config(workspace, db_url, db_username, db_password)
    result = backup_snapshot(workspace, db_config, output, include_files=include_files)
    console.print(
        "[green]Baobab snapshot complete[/green]\n"
        f"Archive: {result.output_file}\n"
        f"Contents: {', '.join(result.included_files)}"
    )


@app.command("restore")
@command_errors
def restore_backup(
    input_file: Path,
    db_url: str | None = None,
    db_username: str | None = None,
    db_password: str | None = None,
    target: Path | None = typer.Option(None, help="Runtime snapshots: NEW directory to restore into, left stopped."),
    recovery_db_url: str | None = typer.Option(None, help="Runtime snapshots on PostgreSQL: empty baobab_recovery_* database."),
    recovery_db_user: str | None = typer.Option(None),
    safety_backup: bool = typer.Option(
        True, "--safety-backup/--no-safety-backup",
        help="Clone: back up the current database and files before replacing them. On by default.",
    ),
) -> None:
    """Clone: restore a backup archive. Runtime: restore a matched snapshot into a new runtime folder."""
    if (input_file / 'snapshot.json').is_file():
        if target is None: raise ValueError('Restore a runtime snapshot into a NEW directory with --target.')
        from baobab_cli.services.managed_apps import restore_snapshot as restore_runtime
        password = prompt('Recovery database password', hide_input=True) if recovery_db_url else None
        restored = restore_runtime(input_file, target, recovery_db_url, recovery_db_user, password)
        console.print(f'Snapshot restored and verified, left stopped: {restored}. The original runtime and database were not changed.')
        return
    workspace = resolve_workspace()
    from baobab_cli.services.local_runtime import load_state
    if load_state(workspace, "engine"):
        raise ValueError("A restore replaces the database. Stop Baobab first: baobab down")
    db_config = build_database_config(workspace, db_url, db_username, db_password)
    if safety_backup and has_database(workspace, db_config):
        kept = backup_snapshot(workspace, db_config, None)
        console.print(f"Current data backed up to {kept.output_file}")
    result = restore_snapshot(workspace, db_config, input_file)
    console.print(
        "[green]Baobab snapshot restored[/green]\n"
        f"Archive: {result.input_file}\n"
        f"Restored: {', '.join(result.restored_files)}"
    )


@app.command("verify")
@command_errors
def verify_backup(input_file: Path) -> None:
    """Check a backup archive or runtime snapshot can be restored, including the site key its Secret values need."""
    if (input_file / 'snapshot.json').is_file():
        from baobab_cli.services.managed_apps import verify_snapshot
        checks = verify_snapshot(input_file)
    else:
        from baobab_cli.services.backup_service import verify_archive
        checks = verify_archive(resolve_workspace(), input_file)
    for check in checks:
        console.print(check)
    console.print("[green]Backup verified.[/green]")


def has_database(workspace, db_config) -> bool:
    """False for a clone whose H2 database was never created; there is nothing to keep."""
    from baobab_cli.services.database_config import is_h2_file_url
    from baobab_cli.services.backup_service import resolve_h2_target_files
    if not is_h2_file_url(db_config.url):
        return True
    return resolve_h2_target_files(workspace, db_config.url)[0].exists()


def build_database_config(
    workspace,
    db_url: str | None,
    db_username: str | None,
    db_password: str | None,
) -> DatabaseConfig:
    resolved = resolve_database_config(workspace)
    url = first_not_none(db_url, resolved.url if resolved else None) or prompt("Baobab datasource JDBC URL")
    username = first_not_none(db_username, resolved.username if resolved else None)
    if username is None:
        username = prompt("Database username")
    password = first_not_none(db_password, resolved.password if resolved else None)
    if password is None:
        password = prompt("Database password", hide_input=True)
    driver_class_name = resolved.driver_class_name if resolved else None
    return DatabaseConfig(url=url, username=username, password=password, driver_class_name=driver_class_name)


def first_not_none(*values: str | None) -> str | None:
    for value in values:
        if value is not None:
            return value
    return None
