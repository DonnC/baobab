from __future__ import annotations

from pathlib import Path

import typer
from rich.console import Console

from baobab_cli.services.backup_service import backup_snapshot, restore_snapshot
from baobab_cli.services.database_config import DatabaseConfig, resolve_database_config
from baobab_cli.services.workspace import resolve_workspace

app = typer.Typer(help="Create a full Baobab PostgreSQL snapshot as a single zip archive.")
console = Console()


@app.command("create")
def create_backup(
    output: Path | None = None,
    db_url: str | None = None,
    db_username: str | None = None,
    db_password: str | None = None,
    include_files: bool = typer.Option(
        False,
        "--include-files/--no-include-files",
        prompt="Include files in this backup?",
        help="Include .baobab/files in the snapshot archive.",
    ),
) -> None:
    workspace = resolve_workspace()
    db_config = build_database_config(workspace, db_url, db_username, db_password)
    result = backup_snapshot(workspace, db_config, output, include_files=include_files)
    console.print(
        "[green]Baobab snapshot complete[/green]\n"
        f"Archive: {result.output_file}\n"
        f"Contents: {', '.join(result.included_files)}"
    )


@app.command("restore")
def restore_backup(
    input_file: Path,
    db_url: str | None = None,
    db_username: str | None = None,
    db_password: str | None = None,
) -> None:
    workspace = resolve_workspace()
    db_config = build_database_config(workspace, db_url, db_username, db_password)
    result = restore_snapshot(workspace, db_config, input_file)
    console.print(
        "[green]Baobab snapshot restored[/green]\n"
        f"Archive: {result.input_file}\n"
        f"Restored: {', '.join(result.restored_files)}"
    )


def build_database_config(
    workspace,
    db_url: str | None,
    db_username: str | None,
    db_password: str | None,
) -> DatabaseConfig:
    resolved = resolve_database_config(workspace)
    url = first_not_none(db_url, resolved.url if resolved else None) or typer.prompt("Baobab datasource JDBC URL")
    username = first_not_none(db_username, resolved.username if resolved else None)
    if username is None:
        username = typer.prompt("Database username")
    password = first_not_none(db_password, resolved.password if resolved else None)
    if password is None:
        password = typer.prompt("Database password", hide_input=True)
    driver_class_name = resolved.driver_class_name if resolved else None
    return DatabaseConfig(url=url, username=username, password=password, driver_class_name=driver_class_name)


def first_not_none(*values: str | None) -> str | None:
    for value in values:
        if value is not None:
            return value
    return None
