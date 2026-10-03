"""Owned-run preflight and database evidence. Secrets stay in memory/environment, never reports."""
import json
from pathlib import Path
from urllib.request import Request, urlopen


def memory_budget(users: int, available: int, *, before_start: bool, database: str = "h2") -> dict:
    reserve = 512 * 1024 * 1024
    # Also protect the host while booting; PostgreSQL preflight temporarily uses two Java nodes.
    startup = (768 if database == "postgres" else 384) * 1024 * 1024 if before_start else 0
    estimated = users * 128 * 1024
    return {"available_bytes": available, "reserve_bytes": reserve, "startup_allowance_bytes": startup,
            "estimated_incremental_bytes": estimated, "allowed": available >= reserve + startup + estimated,
            "note": "Conservative planning allowances, not measured allocations per user/server"}


def prepare_calls(host: str) -> dict[str, str]:
    tokens = {}
    for tenant in ("default", "tenant-alpha"):
        request = Request(host + "/api/auth/login", method="POST",
                          headers={"Content-Type": "application/json", "X-Baobab-Tenant": tenant},
                          data=json.dumps({"username": "developer@baobab.local", "password": "developer-secret"}).encode())
        with urlopen(request, timeout=15) as response:
            session = json.load(response)
        if session.get("user", {}).get("tenantId") != tenant or not session.get("accessToken"):
            raise ValueError("Disposable test login did not return the required tenant identity")
        tokens[tenant] = session["accessToken"]
    return tokens


def seed_reads(host: str, tokens: dict[str, str]) -> dict[str, list[str]]:
    from uuid import uuid4
    fixtures = {}
    for tenant, token in tokens.items():
        fixtures[tenant] = []
        for _ in range(10):
            name = "benchmark-" + str(uuid4())
            request = Request(host + "/api/document/Project", method="POST", headers={
                    "Authorization": "Bearer " + token, "X-Baobab-Tenant": tenant, "Content-Type": "application/json"},
                    data=json.dumps({"project_name": name, "status": "Planning", "start_date": "2026-01-01",
                                     "description": "Benchmark isolated fixture"}).encode())
            with urlopen(request, timeout=30) as response:
                if json.load(response).get("name") != name:
                    raise ValueError("Read fixture did not preserve its identity")
            fixtures[tenant].append(name)
            with urlopen(Request(host + "/api/testing/benchmark/read/read-service?name=" + name, headers={
                    "Authorization": "Bearer " + token, "X-Baobab-Tenant": tenant}), timeout=30):
                pass  # Warm the service cache equally for all read cells, outside measured load.
    return fixtures


def collect_evidence(host: str, tokens: dict[str, str]) -> dict:
    result = {}
    for tenant, token in tokens.items():
        with urlopen(Request(host + "/api/testing/benchmark/evidence", headers={
                "Authorization": "Bearer " + token, "X-Baobab-Tenant": tenant}), timeout=30) as response:
            result[tenant] = json.load(response)
    return result


def write_evidence(root: Path, before: dict, after: dict) -> None:
    # SQL counters are global to this isolated server. Use one snapshot, not a sum across tenants.
    first, last = before["default"]["sql"], after["tenant-alpha"]["sql"]
    result = {"persisted_rows": sum(row["rows"] - before[t]["rows"] for t, row in after.items()),
              "malformed_rows": sum(row["malformedRows"] for row in after.values()),
              "updated_rows": sum(row["updatedRows"] - before[t]["updatedRows"] for t, row in after.items()),
              "audit_versions": sum(row["auditVersions"] - before[t]["auditVersions"] for t, row in after.items()),
              "sql_delta": {key: last[key] - first[key] for key in first},
              "before": before, "after": after,
              "note": "JDBC counters include evidence queries and ancillary framework/auth activity, not disk writes. "
                      "Rows are tenant-scoped benchmark fixtures only. Dispatches have no delivery assertion."}
    (root / "call-evidence.json").write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8")
