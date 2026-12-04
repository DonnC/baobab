"""Write records from a running Baobab as an app data file (baobab/data/seed or baobab/data/sample).

Records are read through the document API, so the file holds exactly what the signed-in user may see. Links between
exported records become {"$ref": key}; links to anything else are dropped, since ids differ on every installation.
Dates can be written relative to today ({"$days": n}) so sample data never looks out of date.
"""
from __future__ import annotations

from dataclasses import dataclass, field
from datetime import date
import json
from pathlib import Path
import re
from urllib.parse import quote, urlencode, urlparse
from urllib.request import Request, urlopen

SYSTEM_FIELDS = {"id", "name", "owner", "created_by", "modified_by", "created_at", "modified_at", "docstatus",
                 "version", "idx", "parent", "parent_type", "parent_field", "tenant_id", "_version"}
COMMENT_FIELDS = ("comment_type", "reference_type", "comment_by", "content")
SYSTEM_AUTHORS = {"admin@baobab.local", "system"}


@dataclass
class DocumentMeta:
    name: str
    fields: dict[str, dict]
    is_child: bool = False

    def links(self) -> dict[str, str]:
        return {name: (spec.get("options") or "").strip() for name, spec in self.fields.items()
                if spec.get("fieldtype", "").lower() == "link" and (spec.get("options") or "").strip()}

    def tables(self) -> dict[str, str]:
        return {name: (spec.get("options") or "").strip() for name, spec in self.fields.items()
                if spec.get("fieldtype", "").lower() in ("table", "childtable")}


@dataclass
class ExportReport:
    records: int = 0
    changes: int = 0
    comments: int = 0
    dropped_links: dict[str, int] = field(default_factory=dict)


def read_app_metadata(module_dir: Path) -> dict[str, DocumentMeta]:
    """The app's documents and their fields, from its metadata files."""
    documents: dict[str, DocumentMeta] = {}
    for path in sorted((module_dir / "src/main/resources/baobab/metadata").glob("*.bresource.json")):
        definition = json.loads(path.read_text(encoding="utf-8"))
        documents[definition["resource_name"]] = DocumentMeta(
            name=definition["resource_name"],
            fields={spec["fieldname"]: spec for spec in definition.get("fields", [])})
    # A document another one holds as table rows is exported inside its parent, never on its own.
    for meta in list(documents.values()):
        for child in meta.tables().values():
            if child in documents:
                documents[child].is_child = True
    return documents


def _slug(text: str) -> str:
    return re.sub(r"[^a-z0-9]+", "-", text.lower()).strip("-") or "record"


def order_documents(documents: list[str], metadata: dict[str, DocumentMeta]) -> list[str]:
    """Documents in an order where a record's links point to records already loaded, as far as cycles allow."""
    remaining = list(documents)
    ordered: list[str] = []
    while remaining:
        def unresolved(doc: str) -> int:
            return sum(1 for target in metadata[doc].links().values() if target in remaining and target != doc)
        ready = [doc for doc in remaining if unresolved(doc) == 0]
        chosen = ready[0] if ready else min(remaining, key=unresolved)  # A cycle: its links become changes.
        ordered.append(chosen)
        remaining.remove(chosen)
    return ordered


def build_data_file(metadata: dict[str, DocumentMeta], records: dict[str, list[dict]], comments: list[dict],
                    today: date, relative_dates: bool) -> tuple[dict, ExportReport]:
    """Turn API records into an app data file: keys, $ref links, optional $days dates and changes for back-links."""
    report = ExportReport()
    order = order_documents(list(records), metadata)
    key_by_id: dict[str, str] = {}
    used: set[str] = set()
    for document in order:
        for record in records[document]:
            base = f"{_slug(document)}-{_slug(str(record.get('name') or record.get('id')))}"
            key, n = base, 1
            while key in used:
                n += 1
                key = f"{base}-{n}"
            used.add(key)
            key_by_id[str(record["id"])] = key

    loaded: set[str] = set()
    out_records: list[dict] = []
    out_changes: list[dict] = []

    def convert_value(meta: DocumentMeta, fieldname: str, value, later: dict | None):
        spec = meta.fields[fieldname]
        fieldtype = spec.get("fieldtype", "").lower()
        if fieldname in meta.links():
            target_key = key_by_id.get(str(value))
            if target_key is None:
                report.dropped_links[f"{meta.name}.{fieldname}"] = report.dropped_links.get(f"{meta.name}.{fieldname}", 0) + 1
                return None
            if later is not None and target_key not in loaded:
                later[fieldname] = {"$ref": target_key}
                return None
            return {"$ref": target_key}
        if fieldtype == "date" and relative_dates and isinstance(value, str) and re.fullmatch(r"\d{4}-\d{2}-\d{2}", value[:10]):
            return {"$days": (date.fromisoformat(value[:10]) - today).days}
        return value

    def convert(meta: DocumentMeta, record: dict, later: dict | None) -> dict:
        values: dict = {}
        for fieldname, value in record.items():
            if fieldname in SYSTEM_FIELDS or fieldname not in meta.fields or value in (None, "", []):
                continue
            if fieldname in meta.tables():
                child = metadata.get(meta.tables()[fieldname])
                if child is not None and isinstance(value, list):
                    rows = [convert(child, row, None) for row in value if isinstance(row, dict)]
                    values[fieldname] = [row for row in rows if row]
                continue
            converted = convert_value(meta, fieldname, value, later)
            if converted is not None:
                values[fieldname] = converted
        return values

    for document in order:
        meta = metadata[document]
        for record in records[document]:
            key = key_by_id[str(record["id"])]
            later: dict = {}
            out_records.append({"key": key, "document": document, "values": convert(meta, record, later)})
            loaded.add(key)
            if later:
                out_changes.append({"record": key, "values": later})
    for comment in comments:
        target = key_by_id.get(str(comment.get("reference_id")))
        # Comments the server wrote itself come from the app's hooks, which write them again on load.
        if target is None or comment.get("comment_by") in SYSTEM_AUTHORS:
            continue
        values = {name: comment[name] for name in COMMENT_FIELDS if comment.get(name) not in (None, "")}
        values["reference_id"] = {"$ref": target}
        out_records.append({"document": "Comment", "values": values})
        report.comments += 1
    report.records = len(out_records)
    report.changes = len(out_changes)
    data: dict = {"records": out_records}
    if out_changes:
        data["changes"] = out_changes
    return data, report


class ApiClient:
    """A signed-in session against a Baobab backend; always signs out."""

    def __init__(self, backend: str, tenant: str):
        parsed = urlparse(backend)
        if parsed.scheme not in ("http", "https") or not parsed.hostname or parsed.username or parsed.query:
            raise ValueError("Pass the backend as an http(s) origin, such as http://127.0.0.1:8080.")
        if parsed.scheme == "http" and parsed.hostname not in ("127.0.0.1", "localhost", "::1"):
            raise ValueError("Use https for a backend that is not on this machine; the password would travel in clear text.")
        self.backend = backend.rstrip("/")
        self.headers = {"Content-Type": "application/json", "X-Baobab-Tenant": tenant}

    def call(self, path: str, body: dict | None = None):
        data = json.dumps(body).encode() if body is not None else None
        with urlopen(Request(self.backend + path, data=data, headers=self.headers), timeout=60) as response:
            return json.load(response), response.headers

    def login(self, username: str, password: str) -> None:
        payload, _ = self.call("/api/auth/login", {"username": username, "password": password})
        self.headers["Authorization"] = "Bearer " + payload["accessToken"]

    def logout(self) -> None:
        try:
            with urlopen(Request(self.backend + "/api/auth/logout", data=b"{}", headers=self.headers), timeout=10):
                pass
        except OSError:
            pass

    def list_all(self, document: str, filters: list | None = None, page: int = 500) -> list[dict]:
        rows: list[dict] = []
        while True:
            query = {"limit": page, "offset": len(rows)}
            if filters:
                query["filters"] = json.dumps(filters)
            batch, headers = self.call(f"/api/document/{quote(document)}?{urlencode(query)}")
            rows.extend(batch)
            total = headers.get("X-Total-Count")
            if not batch or len(batch) < page or (total is not None and len(rows) >= int(total)):
                return rows

    def get(self, document: str, key: str) -> dict:
        payload, _ = self.call(f"/api/document/{quote(document)}/{quote(key)}")
        return payload


def export_app_data(client: ApiClient, metadata: dict[str, DocumentMeta], documents: list[str], *, comments: bool,
                    relative_dates: bool, today: date | None = None) -> tuple[dict, ExportReport]:
    unknown = [doc for doc in documents if doc not in metadata]
    if unknown:
        raise ValueError(f"The app has no document {', '.join(unknown)}; choose from {', '.join(sorted(metadata))}.")
    records = {doc: [client.get(doc, str(row.get("id") or row["name"])) for row in client.list_all(doc)] for doc in documents}
    found_comments: list[dict] = []
    if comments:
        found_comments = client.list_all("Comment", [["reference_type", "in", documents]])
    return build_data_file(metadata, records, found_comments, today or date.today(), relative_dates)
