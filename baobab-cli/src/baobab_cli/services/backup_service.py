from __future__ import annotations

import json
import os
import shutil
import subprocess
import zipfile
from dataclasses import dataclass
from datetime import datetime, timezone
from pathlib import Path

from baobab_cli.services.database_config import DatabaseConfig, is_h2_file_url, is_postgres_url
from baobab_cli.services.workspace import Workspace


@dataclass(frozen=True)
class BackupResult:
    output_file: Path
    included_files: list[str]


@dataclass(frozen=True)
class RestoreResult:
    input_file: Path
    restored_files: list[str]


def backup_snapshot(
    workspace: Workspace,
    db_config: DatabaseConfig,
    output_file: Path | None = None,
    include_files: bool = False,
) -> BackupResult:
    archive_path = ensure_unique_backup_path(output_file or backup_path(workspace, f"baobab_snapshot_{timestamp()}.zip"))
    archive_path.parent.mkdir(parents=True, exist_ok=True)
    manifest_filename = archive_path.stem + ".json"
    temp_manifest = workspace.backups_dir / manifest_filename

    manifest = {
        "scope": "baobab-snapshot",
        "database": db_config.database_name,
        "created_at": iso_now(),
        "jdbc_url": db_config.url,
        "host": db_config.host,
        "port": db_config.port,
        "files_included": include_files,
    }

    included_files: list[str]
    with zipfile.ZipFile(archive_path, "w", compression=zipfile.ZIP_DEFLATED) as archive:
        if is_postgres_url(db_config.url):
            pg_dump = resolve_pg_dump()
            sql_filename = archive_path.stem + ".sql"
            temp_sql = workspace.backups_dir / sql_filename
            command = [
                pg_dump,
                f"--dbname={normalized_connection_url(db_config)}",
                "--format=plain",
                "--no-owner",
                "--no-privileges",
                f"--file={temp_sql}",
            ]
            run_pg_dump(command, db_config.password)
            manifest["included"] = ["full database dump"]
            archive.write(temp_sql, arcname=sql_filename)
            temp_sql.unlink(missing_ok=True)
            included_files = [sql_filename]
        elif is_h2_file_url(db_config.url):
            sql_filename = archive_path.stem + ".sql"
            temp_sql = workspace.backups_dir / sql_filename
            export_h2_database(db_config, temp_sql)
            manifest["included"] = [sql_filename]
            archive.write(temp_sql, arcname=sql_filename)
            temp_sql.unlink(missing_ok=True)
            included_files = [sql_filename]
        else:
            raise ValueError("Backup commands currently support only jdbc:postgresql and jdbc:h2:file URLs.")

        if include_files and workspace.files_dir.exists():
            included_files.extend(archive_files_directory(archive, workspace.files_dir))

        temp_manifest.write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
        archive.write(temp_manifest, arcname=manifest_filename)
    temp_manifest.unlink(missing_ok=True)

    return BackupResult(output_file=archive_path, included_files=[*included_files, manifest_filename])


def resolve_pg_dump() -> str:
    executable = shutil.which("pg_dump")
    if executable is None:
        raise ValueError("pg_dump was not found on PATH.")
    return executable


def resolve_psql() -> str:
    executable = shutil.which("psql")
    if executable is None:
        raise ValueError("psql was not found on PATH.")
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


def run_psql(command: list[str], password: str) -> None:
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
            "psql restore failed.\n"
            f"stdout:\n{completed.stdout}\n"
            f"stderr:\n{completed.stderr}"
        )


def resolve_java() -> str:
    java_home = os.getenv("JAVA_HOME")
    if java_home:
        candidate = Path(java_home) / "bin" / ("java.exe" if os.name == "nt" else "java")
        if candidate.exists():
            return str(candidate)
    executable = shutil.which("java")
    if executable is None:
        raise ValueError("java was not found on PATH and JAVA_HOME is not set.")
    return executable


def resolve_h2_jar() -> Path:
    candidates = [
        Path.home() / ".m2" / "repository" / "com" / "h2database" / "h2",
    ]
    jars: list[Path] = []
    for root in candidates:
        if not root.exists():
            continue
        jars.extend(path for path in root.rglob("h2-*.jar") if not path.name.endswith("-sources.jar"))
    if not jars:
        raise ValueError("No H2 jar was found in the local Maven repository.")
    return sorted(jars)[-1]


def export_h2_database(db_config: DatabaseConfig, output_file: Path) -> None:
    java = resolve_java()
    h2_jar = resolve_h2_jar()
    command = [
        java,
        "-cp",
        str(h2_jar),
        "org.h2.tools.Script",
        "-url",
        db_config.url,
        "-user",
        db_config.username,
        "-password",
        db_config.password,
        "-script",
        str(output_file),
    ]
    completed = subprocess.run(
        command,
        text=True,
        capture_output=True,
        check=False,
    )
    if completed.returncode != 0:
        raise ValueError(
            "H2 live export failed.\n"
            f"stdout:\n{completed.stdout}\n"
            f"stderr:\n{completed.stderr}"
        )


def normalized_connection_url(db_config: DatabaseConfig) -> str:
    return db_config.url.removeprefix("jdbc:")


def backup_path(workspace: Workspace, filename: str) -> Path:
    return workspace.backups_dir / filename


def ensure_unique_backup_path(path: Path) -> Path:
    if not path.exists():
        return path
    suffix_index = 1
    while True:
        candidate = path.with_name(f"{path.stem}_{suffix_index}{path.suffix}")
        if not candidate.exists():
            return candidate
        suffix_index += 1


def resolve_h2_files(workspace: Workspace, jdbc_url: str) -> list[Path]:
    descriptor = jdbc_url.split("jdbc:h2:file:", 1)[1].split(";", 1)[0]
    candidate = Path(descriptor)
    candidates: list[Path]
    if candidate.is_absolute():
        candidates = [candidate]
    else:
        candidates = [
            (workspace.root / candidate).resolve(),
            (workspace.server_dir / candidate).resolve(),
        ]

    selected_base: Path | None = None
    for resolved in candidates:
        if resolved.with_suffix(".mv.db").exists() or resolved.with_suffix(".trace.db").exists():
            selected_base = resolved
            break
    if selected_base is None:
        raise ValueError(
            f"No H2 database files were found for {jdbc_url}. "
            f"Checked: {', '.join(str(candidate) for candidate in candidates)}"
        )
    return [file for file in [selected_base.with_suffix(".mv.db"), selected_base.with_suffix(".trace.db")] if file.exists()]


def restore_snapshot(workspace: Workspace, db_config: DatabaseConfig, input_file: Path) -> RestoreResult:
    archive_path = input_file.expanduser().resolve()
    if not archive_path.exists():
        raise ValueError(f"Backup archive does not exist: {archive_path}")

    temp_dir = workspace.backups_dir / f"restore_{timestamp()}"
    temp_dir.mkdir(parents=True, exist_ok=True)
    try:
        with zipfile.ZipFile(archive_path, "r") as archive:
            archive.extractall(temp_dir)

        if is_postgres_url(db_config.url):
            sql_files = sorted(temp_dir.glob("*.sql"))
            if not sql_files:
                raise ValueError("Backup archive does not contain a PostgreSQL SQL dump.")
            psql = resolve_psql()
            command = [
                psql,
                normalized_connection_url(db_config),
                "--file",
                str(sql_files[0]),
            ]
            run_psql(command, db_config.password)
            restored_files = [sql_files[0].name]
        elif is_h2_file_url(db_config.url):
            sql_files = sorted(temp_dir.glob("*.sql"))
            if sql_files:
                restore_h2_database(db_config, sql_files[0])
                restored_files = [sql_files[0].name]
            else:
                target_files = resolve_h2_target_files(workspace, db_config.url)
                restored_files = []
                for target in target_files:
                    source = temp_dir / target.name
                    if source.exists():
                        target.parent.mkdir(parents=True, exist_ok=True)
                        shutil.copy2(source, target)
                        restored_files.append(target.name)
                if not restored_files:
                    raise ValueError("Backup archive does not contain matching H2 database files.")
        else:
            raise ValueError("Restore commands currently support only jdbc:postgresql and jdbc:h2:file URLs.")

        restored_files.extend(restore_files_directory(workspace, temp_dir))

        return RestoreResult(input_file=archive_path, restored_files=restored_files)
    finally:
        shutil.rmtree(temp_dir, ignore_errors=True)


def resolve_h2_target_files(workspace: Workspace, jdbc_url: str) -> list[Path]:
    descriptor = jdbc_url.split("jdbc:h2:file:", 1)[1].split(";", 1)[0]
    candidate = Path(descriptor)
    if candidate.is_absolute():
        base = candidate
    else:
        root_candidate = (workspace.root / candidate).resolve()
        server_candidate = (workspace.server_dir / candidate).resolve()
        if root_candidate.with_suffix(".mv.db").exists() or root_candidate.with_suffix(".trace.db").exists():
            base = root_candidate
        elif server_candidate.with_suffix(".mv.db").exists() or server_candidate.with_suffix(".trace.db").exists():
            base = server_candidate
        else:
            base = root_candidate
    return [base.with_suffix(".mv.db"), base.with_suffix(".trace.db")]


def restore_h2_database(db_config: DatabaseConfig, script_file: Path) -> None:
    java = resolve_java()
    h2_jar = resolve_h2_jar()
    command = [
        java,
        "-cp",
        str(h2_jar),
        "org.h2.tools.RunScript",
        "-url",
        db_config.url,
        "-user",
        db_config.username,
        "-password",
        db_config.password,
        "-script",
        str(script_file),
    ]
    completed = subprocess.run(
        command,
        text=True,
        capture_output=True,
        check=False,
    )
    if completed.returncode != 0:
        raise ValueError(
            "H2 restore failed.\n"
            f"stdout:\n{completed.stdout}\n"
            f"stderr:\n{completed.stderr}"
        )


def archive_files_directory(archive: zipfile.ZipFile, files_dir: Path) -> list[str]:
    included_files: list[str] = []
    for path in sorted(files_dir.rglob("*")):
        if not path.is_file():
            continue
        archive_name = Path(".baobab") / "files" / path.relative_to(files_dir)
        archive.write(path, arcname=str(archive_name).replace("\\", "/"))
        included_files.append(str(archive_name).replace("\\", "/"))
    return included_files


def restore_files_directory(workspace: Workspace, extracted_root: Path) -> list[str]:
    extracted_files_root = extracted_root / ".baobab" / "files"
    if not extracted_files_root.exists():
        return []
    restored_files: list[str] = []
    for path in sorted(extracted_files_root.rglob("*")):
        if not path.is_file():
            continue
        target = workspace.files_dir / path.relative_to(extracted_files_root)
        target.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(path, target)
        restored_files.append(str(Path(".baobab") / "files" / path.relative_to(extracted_files_root)).replace("\\", "/"))
    return restored_files


def iso_now() -> str:
    return datetime.now(timezone.utc).isoformat()


def timestamp() -> str:
    return datetime.now(timezone.utc).strftime("%Y%m%dT%H%M%SZ")
