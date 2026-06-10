from __future__ import annotations

from pathlib import Path

import typer
from rich.console import Console

from baobab_cli.services.backup_service import backup_snapshot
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
) -> None:
    workspace = resolve_workspace()
    db_config = build_database_config(workspace, db_url, db_username, db_password)
    result = backup_snapshot(workspace, db_config, output)
    console.print(
        "[green]Baobab snapshot complete[/green]\n"
        f"Archive: {result.output_file}\n"
        f"Contents: {', '.join(result.included_files)}"
    )


def build_database_config(
    workspace,
    db_url: str | None,
    db_username: str | None,
    db_password: str | None,
) -> DatabaseConfig:
    resolved = resolve_database_config(workspace)
    url = db_url or (resolved.url if resolved else None) or typer.prompt("Baobab datasource JDBC URL")
    username = db_username or (resolved.username if resolved else None) or typer.prompt("Database username")
    password = db_password or (resolved.password if resolved else None) or typer.prompt(
        "Database password",
        hide_input=True,
    )
    driver_class_name = resolved.driver_class_name if resolved else None
    return DatabaseConfig(url=url, username=username, password=password, driver_class_name=driver_class_name)
