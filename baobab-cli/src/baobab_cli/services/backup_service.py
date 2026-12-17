from __future__ import annotations

import json
import re
import os
import shutil
import subprocess
import zipfile
from dataclasses import dataclass
from datetime import datetime, timezone
from pathlib import Path
from typing import Callable

from baobab_cli.services.database_config import DatabaseConfig, is_h2_file_url, is_postgres_url
from baobab_cli.services import secret_keys
from baobab_cli.services.java_runtime import resolve_java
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
    include_files: bool = True,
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
        # The site keys travel with the data (keys/<id>.key) so a restore can always read its Secret values.
        "secret_key_id": secret_keys.current_id(workspace.root),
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
                f"--username={db_config.username}",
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

        for kept_id, material in secret_keys.keyring(workspace.root).items():
            archive.writestr(f"{KEYS_FOLDER}/{kept_id}.key", material + "\n")
            included_files.append(f"{KEYS_FOLDER}/{kept_id}.key")

        temp_manifest.write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
        archive.write(temp_manifest, arcname=manifest_filename)
    temp_manifest.unlink(missing_ok=True)
    if os.name != "nt":
        archive_path.chmod(0o600)  # It holds the database and the site keys.

    return BackupResult(output_file=archive_path, included_files=[*included_files, manifest_filename])


KEYS_FOLDER = "keys"


def archive_keys(archive_path: Path) -> dict[str, str]:
    """The site keys a backup carries, by id."""
    with zipfile.ZipFile(archive_path, "r") as archive:
        return {Path(name).stem: archive.read(name).decode("ascii").strip()
                for name in archive.namelist() if name.startswith(KEYS_FOLDER + "/") and name.endswith(".key")}


def read_manifest(archive_path: Path) -> dict:
    """The snapshot manifest inside a backup archive; empty for archives made without one."""
    try:
        with zipfile.ZipFile(archive_path, "r") as archive:
            for name in archive.namelist():
                if name.endswith(".json") and "/" not in name:
                    manifest = json.loads(archive.read(name))
                    if isinstance(manifest, dict) and manifest.get("scope") == "baobab-snapshot":
                        return manifest
    except (OSError, zipfile.BadZipFile, ValueError) as error:
        raise ValueError(f"{archive_path} is not a readable Baobab backup.") from error
    return {}


def verify_archive(workspace: Workspace, input_file: Path) -> list[str]:
    """Checks a backup archive can be restored here, without restoring it."""
    archive_path = input_file.expanduser().resolve()
    manifest = read_manifest(archive_path)
    with zipfile.ZipFile(archive_path, "r") as archive:
        broken = archive.testzip()
        if broken:
            raise ValueError(f"{archive_path} is damaged: {broken} does not match its checksum.")
        names = archive.namelist()
    if not any(name.endswith(".sql") and "/" not in name for name in names):
        raise ValueError(f"{archive_path} has no database dump.")
    created = f", created {manifest['created_at']}" if manifest.get("created_at") else ", no manifest"
    checks = [f"Archive intact: {len(names)} entries, database dump present{created}."]
    recorded = manifest.get("secret_key_id")
    secret_keys.check(workspace.root, archive_keys(archive_path), recorded)
    checks.append(f"Secret values use site key {recorded}, which a restore here can read." if recorded
                  else "No site key was recorded, so none is needed to read it.")
    return checks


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
        text=True, encoding="utf-8", errors="replace",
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
        text=True, encoding="utf-8", errors="replace",
        capture_output=True,
        check=False,
    )
    if completed.returncode != 0:
        raise ValueError(
            "psql restore failed.\n"
            f"stdout:\n{completed.stdout}\n"
            f"stderr:\n{completed.stderr}"
        )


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
        text=True, encoding="utf-8", errors="replace",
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

    needed = read_manifest(archive_path).get("secret_key_id")
    carried = archive_keys(archive_path)
    secret_keys.check(workspace.root, carried, needed)
    temp_dir = workspace.backups_dir / f"restore_{timestamp()}"
    temp_dir.mkdir(parents=True, exist_ok=True)
    undo: list[Callable[[], None]] = []
    keep = False
    try:
        with zipfile.ZipFile(archive_path, "r") as archive:
            archive.extractall(temp_dir)
        # Everything slow or likely to fail first. The database goes last: it changes in one step, or not at all.
        switch_database, restored_files = stage_database(workspace, db_config, temp_dir)
        restored_files.extend(restore_files_directory(workspace, temp_dir, undo))
        undo.append(secret_keys.remember(workspace.root))
        secret_keys.install(workspace.root, carried, needed)
        restored_files.extend(f"{KEYS_FOLDER}/{kept_id}.key" for kept_id in carried)
        switch_database()
        return RestoreResult(input_file=archive_path, restored_files=restored_files)
    except BaseException as error:
        try:
            for step in reversed(undo):
                step()
        except OSError as problem:
            keep = True
            raise ValueError(f"The restore failed ({error}), and putting the files or keys back failed too ({problem}). "
                             f"The database was not changed. The files it had replaced are in {temp_dir / 'replaced'}.") from error
        raise
    finally:
        if not keep:
            shutil.rmtree(temp_dir, ignore_errors=True)


def stage_database(workspace: Workspace, db_config: DatabaseConfig, temp_dir: Path) -> tuple[Callable[[], None], list[str]]:
    """Prepares the archive's database, and returns the single step that puts it in place."""
    sql_files = sorted(temp_dir.glob("*.sql"))
    if is_postgres_url(db_config.url):
        if not sql_files:
            raise ValueError("Backup archive does not contain a PostgreSQL SQL dump.")
        # The dump replaces the database: drop the current tables in the same transaction, so a
        # failure leaves the database as it was.
        wrapper = temp_dir / "restore.psql"
        wrapper.write_text(postgres_reset_script(sql_files[0]), encoding="utf-8")
        command = [
            resolve_psql(),
            normalized_connection_url(db_config),
            f"--username={db_config.username}",
            "--set=ON_ERROR_STOP=1",
            "--single-transaction",
            "--file",
            str(wrapper),
        ]
        return lambda: run_psql(command, db_config.password), [sql_files[0].name]
    if not is_h2_file_url(db_config.url):
        raise ValueError("Restore commands currently support only jdbc:postgresql and jdbc:h2:file URLs.")
    target, trace = resolve_h2_target_files(workspace, db_config.url)
    if sql_files:
        loaded = load_h2_script(db_config, sql_files[0], temp_dir)
        names = [sql_files[0].name]
    else:
        loaded = temp_dir / target.name
        names = [target.name]
        if not loaded.exists():
            raise ValueError("Backup archive does not contain matching H2 database files.")
    # Beside the current file, so that putting it in place is a rename.
    target.parent.mkdir(parents=True, exist_ok=True)
    staged = temp_dir / "staged"
    if target.parent.stat().st_dev != temp_dir.stat().st_dev:
        staged = target.with_name(target.name + ".restoring")
    shutil.move(str(loaded), str(staged))

    def switch() -> None:
        try:
            os.replace(staged, target)
        except OSError:
            staged.unlink(missing_ok=True)
            raise
        trace.unlink(missing_ok=True)
    return switch, names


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


def postgres_reset_script(dump: Path) -> str:
    text = dump.read_text(encoding="utf-8", errors="replace")
    creates_public = re.search(r"^CREATE SCHEMA public;", text, re.MULTILINE) is not None
    lines = ["DROP SCHEMA IF EXISTS public CASCADE;"]
    if not creates_public:
        lines.append("CREATE SCHEMA public;")
    lines.append(f"\\i '{dump.as_posix()}'")
    return "\n".join(lines) + "\n"


def load_h2_script(db_config: DatabaseConfig, script_file: Path, work_dir: Path) -> Path:
    """Loads the script into a new H2 file."""
    base = work_dir / "restored"
    options = db_config.url.split(";", 1)[1] if ";" in db_config.url else ""
    url = f"jdbc:h2:file:{base.as_posix()}" + (f";{options}" if options else "")
    restore_h2_database(DatabaseConfig(url, db_config.username, db_config.password), script_file)
    return base.with_suffix(".mv.db")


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
        text=True, encoding="utf-8", errors="replace",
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


def restore_files_directory(workspace: Workspace, extracted_root: Path, undo: list[Callable[[], None]]) -> list[str]:
    """Copies the archive's uploads in. Each file it replaces is kept until the restore is done."""
    extracted_files_root = extracted_root / ".baobab" / "files"
    if not extracted_files_root.exists():
        return []
    kept_root = extracted_root / "replaced"
    restored_files: list[str] = []
    for path in sorted(extracted_files_root.rglob("*")):
        if not path.is_file():
            continue
        relative = path.relative_to(extracted_files_root)
        target = workspace.files_dir / relative
        target.parent.mkdir(parents=True, exist_ok=True)
        if target.exists():
            kept = kept_root / relative
            kept.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(target, kept)
            undo.append(lambda kept=kept, target=target: shutil.copy2(kept, target))
        else:
            undo.append(lambda target=target: target.unlink(missing_ok=True))
        shutil.copy2(path, target)
        restored_files.append((Path(".baobab") / "files" / relative).as_posix())
    return restored_files


def iso_now() -> str:
    return datetime.now(timezone.utc).isoformat()


def timestamp() -> str:
    return datetime.now(timezone.utc).strftime("%Y%m%dT%H%M%SZ")
