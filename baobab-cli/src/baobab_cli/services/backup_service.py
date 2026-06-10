from __future__ import annotations

import json
import os
import shutil
import subprocess
import zipfile
from dataclasses import dataclass
from datetime import datetime, timezone
from pathlib import Path

from baobab_cli.services.database_config import DatabaseConfig, ensure_postgres_url
from baobab_cli.services.workspace import Workspace


@dataclass(frozen=True)
class BackupResult:
    output_file: Path
    included_files: list[str]


def backup_snapshot(workspace: Workspace, db_config: DatabaseConfig, output_file: Path | None = None) -> BackupResult:
    ensure_postgres_url(db_config.url)
    pg_dump = resolve_pg_dump()
    archive_path = output_file or backup_path(workspace, f"baobab_snapshot_{timestamp()}.zip")
    archive_path.parent.mkdir(parents=True, exist_ok=True)

    sql_filename = archive_path.stem + ".sql"
    manifest_filename = archive_path.stem + ".json"
    temp_sql = workspace.backups_dir / sql_filename
    temp_manifest = workspace.backups_dir / manifest_filename

    command = [
        pg_dump,
        f"--dbname={normalized_connection_url(db_config)}",
        "--format=plain",
        "--no-owner",
        "--no-privileges",
        f"--file={temp_sql}",
    ]
    run_pg_dump(command, db_config.password)

    manifest = {
        "scope": "baobab-snapshot",
        "database": db_config.database_name,
        "created_at": iso_now(),
        "jdbc_url": db_config.url,
        "host": db_config.host,
        "port": db_config.port,
        "included": ["full database dump"],
    }
    temp_manifest.write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")

    with zipfile.ZipFile(archive_path, "w", compression=zipfile.ZIP_DEFLATED) as archive:
        archive.write(temp_sql, arcname=sql_filename)
        archive.write(temp_manifest, arcname=manifest_filename)

    temp_sql.unlink(missing_ok=True)
    temp_manifest.unlink(missing_ok=True)

    return BackupResult(output_file=archive_path, included_files=[sql_filename, manifest_filename])


def resolve_pg_dump() -> str:
    executable = shutil.which("pg_dump")
    if executable is None:
        raise ValueError("pg_dump was not found on PATH.")
    return executable


def run_pg_dump(command: list[str], password: str) -> None:
    environment = os.environ.copy()
    environment["PGPASSWORD"] = password
    completed = subprocess.run(
        command,
        env=environment,
        text=True,
        capture_output=True,
        check=False,
    )
    if completed.returncode != 0:
        raise ValueError(
            "pg_dump failed.\n"
            f"stdout:\n{completed.stdout}\n"
            f"stderr:\n{completed.stderr}"
        )


def normalized_connection_url(db_config: DatabaseConfig) -> str:
    return db_config.url.removeprefix("jdbc:")


def backup_path(workspace: Workspace, filename: str) -> Path:
    return workspace.backups_dir / filename


def iso_now() -> str:
    return datetime.now(timezone.utc).isoformat()


def timestamp() -> str:
    return datetime.now(timezone.utc).strftime("%Y%m%dT%H%M%SZ")
