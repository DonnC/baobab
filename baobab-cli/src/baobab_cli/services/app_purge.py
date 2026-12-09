"""Remove everything an app left in the database and files folder, so installing it again starts clean.

The plan comes from the app's own files: its document metadata, the tables its changelogs create and their
changeset ids. A Java tool shipped in the server applies it offline, on H2 or PostgreSQL, with Baobab stopped.
"""
from __future__ import annotations

import json
import os
from pathlib import Path
import re
import subprocess
import tempfile
import zipfile

from baobab_cli.services.workspace import Workspace

METADATA = re.compile(r"(?:^|/)baobab/metadata/[^/]+\.bresource\.json$")
CHANGELOG = re.compile(r"(?:^|/)db/changelog/(?:updates/)?[^/]+\.(?:xml|ya?ml)$")
CHANGESET_ID = re.compile(r"<changeSet\b[^>]*\bid=\"([^\"]+)\"|^\s*-?\s*id:\s*['\"]?([^'\"\s]+)", re.MULTILINE)
CREATE_TABLE = re.compile(r"<createTable\b[^>]*\btableName=\"([^\"]+)\"|createTable:\s*\n\s*tableName:\s*['\"]?([^'\"\s]+)")


def _app_files(module: Path) -> dict[str, bytes]:
    """The app's metadata and changelogs, from source folders in a clone or from app.jar on a server."""
    found: dict[str, bytes] = {}
    for path in module.rglob("*"):
        relative = path.relative_to(module).as_posix()
        if "/target/" in f"/{relative}" or not path.is_file():
            continue
        if METADATA.search(relative) or CHANGELOG.search(relative):
            found.setdefault(relative, path.read_bytes())
    for jar in module.glob("*.jar"):
        with zipfile.ZipFile(jar) as archive:
            for name in archive.namelist():
                if METADATA.search(name) or CHANGELOG.search(name):
                    found.setdefault(name, archive.read(name))
    return found


def build_plan(workspace: Workspace, module: Path, manifest: dict) -> dict:
    documents: list[str] = []
    tables: list[str] = []
    changelogs: list[dict] = []
    for name, data in sorted(_app_files(module).items()):
        text = data.decode("utf-8", errors="replace")
        if METADATA.search(name):
            definition = json.loads(text)
            if definition.get("resource_name") not in documents:
                documents.append(definition["resource_name"])
            if definition.get("table_name") and definition["table_name"] not in tables:
                tables.append(definition["table_name"])
        else:
            ids = [first or second for first, second in CHANGESET_ID.findall(text)]
            if ids:
                changelogs.append({"file": Path(name).name, "ids": ids})
            for first, second in CREATE_TABLE.findall(text):
                table = first or second
                if table not in tables:
                    tables.append(table)
    # An app with no documents, such as a bot-only app, still leaves its install record, module permissions,
    # pages, jobs and migration ledger behind; those are matched by its id and package.
    # The other apps' ids keep this app's purge off their custom fields when one prefix starts with another
    # (custom_hr_ and custom_hr_extra_).
    from baobab_cli.services.installed_apps_state import load_installed_apps_state
    others = sorted({entry.app_id for entry in load_installed_apps_state(workspace).apps if entry.app_id != manifest["app_id"]})
    return {"appId": manifest["app_id"], "packageName": manifest.get("package_name", ""), "documents": documents,
            "tables": tables, "changelogs": changelogs, "filesRoot": str(workspace.files_dir), "otherAppIds": others}


def _server_jar(workspace: Workspace) -> Path:
    packaged = workspace.server_dir / "server.jar"
    if packaged.is_file():
        return packaged
    from baobab_cli.services.maven import server_jar_path
    return server_jar_path(workspace.server_dir)


def purge(workspace: Workspace, module: Path, manifest: dict) -> dict:
    """Applies the purge and returns what it removed. Baobab must be stopped."""
    from baobab_cli.services.database_config import resolve_database_config
    from baobab_cli.services.java_runtime import resolve_java
    database = resolve_database_config(workspace)
    if database is None:
        raise ValueError("Cannot find this workspace's database settings; nothing was removed.")
    plan = build_plan(workspace, module, manifest)
    with tempfile.TemporaryDirectory(prefix="baobab-purge-") as directory:
        folder = Path(directory)
        with zipfile.ZipFile(_server_jar(workspace)) as server:
            for name in server.namelist():
                jar = Path(name).name
                if name.startswith("BOOT-INF/lib/") and jar.endswith(".jar") and jar.startswith(("baobab-core-", "h2-", "postgresql-", "jackson-")):
                    (folder / jar).write_bytes(server.read(name))
        (folder / "plan.json").write_text(json.dumps(plan, indent=2), encoding="utf-8")
        environment = {k: v for k, v in os.environ.items() if not k.startswith(("SPRING_", "BAOBAB_"))}
        environment.update(BAOBAB_PURGE_URL=database.url, BAOBAB_PURGE_USER=database.username or "",
                           BAOBAB_PURGE_PASSWORD=database.password or "")
        report_path = folder / "report.json"
        completed = subprocess.run([resolve_java(), "-Duser.timezone=UTC", "-cp", str(folder / "*"), "com.baobab.core.tools.AppDataPurge",
                                    str(folder / "plan.json"), str(report_path)], cwd=workspace.root, env=environment,
                                   capture_output=True, text=True, timeout=600)
        if completed.returncode:
            detail = (completed.stderr or completed.stdout).strip().splitlines()[-1:] or ["no output"]
            raise ValueError(f"Removing {manifest['app_id']}'s data failed: {detail[0]}. The backup taken before it is intact.")
        report = json.loads(report_path.read_text(encoding="utf-8"))
    # Generated schema changelogs for the app's documents are rebuilt on the next install.
    for root in (workspace.config_dir / "runtime-schema", workspace.config_dir / "schema"):
        for document in plan["documents"]:
            for prefix in ("runtime_prepare_", "runtime_relations_"):
                (root / f"{prefix}{document.lower()}.xml").unlink(missing_ok=True)
    report["documents"] = plan["documents"]
    return report


def summary(report: dict) -> str:
    rows = sum(report.get("rows", {}).values())
    return (f"{len(report.get('tablesDropped', []))} tables, {rows} rows in shared tables, "
            f"{report.get('filesRemoved', 0)} files")
