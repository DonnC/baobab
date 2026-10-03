"""A finite, explicit call-path matrix. Every cell owns a fresh database and server."""
from __future__ import annotations

import json
import math
import subprocess
from pathlib import Path
from uuid import uuid4
from baobab_cli.services.load_testing import run_load_test

BOUNDARY = "HTTP authentication, Project CREATE permission, trusted tenant, parameter binding, transaction"
PATHS = {
    "rest": {"unit": "rows", "preserves": BOUNDARY + ", normal generic REST normalization/formatting, document lifecycle",
             "bypasses": "nothing intentionally; one HTTP request per row"},
    "service": {"unit": "rows", "preserves": BOUNDARY + ", DocumentService naming/defaults/validation/hooks/cache and configured audit",
                "bypasses": "generic REST payload normalization, attachment rebinding and response formatting"},
    "db-save": {"unit": "rows", "preserves": BOUNDARY + ", metadata physical/JSON storage, tenant enforcement, delta engine and related flush",
                "bypasses": "DocumentService validation/naming/defaults/hooks/audit/cache; fixture supplies system fields"},
    "db-append": {"unit": "rows", "preserves": BOUNDARY + ", metadata physical/JSON storage and tenant enforcement",
                  "bypasses": "DocumentService lifecycle/cache; update probe, delta engine and related flush; known-new rows only"},
    "sql-single": {"unit": "rows", "preserves": BOUNDARY + ", fixed Project SQL schema and fixture system fields",
                   "bypasses": "metadata planning, document lifecycle, related writes and cache; one execute per row"},
    "sql-batch": {"unit": "rows", "preserves": BOUNDARY + ", fixed Project SQL schema and fixture system fields",
                  "bypasses": "same guarantees skipped as sql-single; one JDBC batch per request"},
    "notify-service": {"unit": "messages", "preserves": BOUNDARY + ", RealtimeService message shaping and local event/listener dispatch",
                       "bypasses": "document persistence and lifecycle; no receiver/delivery assertion"},
    "notify-direct": {"unit": "messages", "preserves": BOUNDARY + ", same RealtimePublisher and message payload",
                      "bypasses": "RealtimeService validation/defaults/local events/listeners; no receiver/delivery assertion"},
}
for path, reference in [("service-update", "service"), ("db-update", "db-save"), ("sql-update", "sql-single")]:
    PATHS[path] = {**PATHS[reference], "preserves": PATHS[reference]["preserves"] +
                  ", Project WRITE permission; insert then status update in the same transaction",
                  "operation": "insert+update (2 mutations per row unit)"}
PATHS.update({
    "read-service": {"unit": "reads", "preserves": "HTTP auth, Project READ permission, tenant, DocumentService hydration/cache",
                     "bypasses": "full REST response formatting; hot fixed working set only"},
    "read-db": {"unit": "reads", "preserves": "HTTP auth, Project READ permission, tenant, BaobabDB full document hydration",
                "bypasses": "DocumentService cache and adapter selection; returns name only after hydration"},
    "read-value": {"unit": "reads", "preserves": "HTTP auth, Project READ permission, tenant, metadata single-value query",
                   "bypasses": "document hydration, relation expansion and DocumentService cache"},
    "read-sql": {"unit": "reads", "preserves": "HTTP auth, Project READ permission, tenant predicate, bound single-column query",
                 "bypasses": "metadata planning, hydration, adapters and DocumentService cache"},
})


def validate_matrix(paths: str, levels: str, duration: int, spawn_rate: float, batch_size: int):
    selected = paths.split(",")
    try:
        users = [int(value) for value in levels.split(",")]
    except ValueError as error:
        raise ValueError("Levels must be comma-separated integer user counts") from error
    if not selected or any(path not in PATHS for path in selected) or len(set(selected)) != len(selected):
        raise ValueError("Paths must be unique names from: " + ",".join(PATHS))
    if not users or len(set(users)) != len(users) or any(user < 1 or user > 10000 for user in users):
        raise ValueError("Levels must be unique user counts in 1..10000")
    if not 1 <= batch_size <= 100 or duration < 1 or not math.isfinite(spawn_rate) or spawn_rate <= 0:
        raise ValueError("Batch size must be 1..100; duration and spawn rate must be positive")
    if max(users) / spawn_rate >= duration:
        raise ValueError("Duration must exceed users / spawn-rate at every level")
    return selected, users


def run_matrix(workspace, *, paths: str, levels: str, duration: int, spawn_rate: float,
               batch_size: int, database: str, build: bool, timeout: int, repetitions: int = 1,
               label: str = "call-matrix") -> Path:
    selected, users = validate_matrix(paths, levels, duration, spawn_rate, batch_size)
    if repetitions < 1 or repetitions > 10:
        raise ValueError("Repetitions must be 1..10")
    if database not in {"h2", "postgres"}:
        raise ValueError("Database must be h2 or postgres")
    if not label.strip() or len(label) > 80:
        raise ValueError("Matrix label must contain 1..80 characters")
    group = str(uuid4())
    destination = workspace.config_dir / "test-runs" / ("matrix-" + group)
    destination.mkdir(parents=True, exist_ok=False)
    cells = []
    failures = []
    try:
        for repeat in range(repetitions):
            # Rotate ordering between repetitions to reduce systematic host/time bias.
            ordered = selected[repeat % len(selected):] + selected[:repeat % len(selected)]
            for count in users:
                for path in ordered:
                    print(f"Benchmark {path}: {count} users, repetition {repeat + 1}", flush=True)
                    before = set((workspace.config_dir / "test-runs").glob("*/run.json"))
                    row = {"path": path, "users": count, "repetition": repeat + 1, "contract": PATHS[path], "label": label.strip()}
                    try:
                        result = run_load_test(workspace, users=count, spawn_rate=spawn_rate, duration=duration,
                                               scenario="calls", build=build, timeout=timeout, database=database,
                                               label=f"{label.strip()}:{path}:r{repeat + 1}", call_path=path, batch_size=batch_size)
                        row.update(status="passed", run=str(result))
                    except (ValueError, OSError, subprocess.TimeoutExpired) as error:
                        row.update(status="failed", error=str(error))
                        failures.append(f"{path}/{count}/r{repeat + 1}")
                        created = set((workspace.config_dir / "test-runs").glob("*/run.json")) - before
                        if len(created) == 1:
                            row["run"] = str(created.pop().parent)
                    cells.append(row)
                    if row.get("run"):
                        build = False  # Same built JAR for remaining cells, including workload failures.
                    elif row["status"] == "failed":
                        raise ValueError(row["error"])  # Setup/build failure is not a stress result.
                    write_matrix_report(destination, cells)
    finally:
        write_matrix_report(destination, cells)
    if failures:
        raise ValueError(f"Benchmark cells failed: {', '.join(failures)}. Evidence: {destination}")
    return destination


def write_matrix_report(destination: Path, cells: list[dict]) -> None:
    (destination / "matrix.json").write_text(json.dumps(cells, indent=2) + "\n", encoding="utf-8")
    lines = ["# Call path comparison", "", "Fresh disposable database per cell; single local generator. "
             "These are measured workload results, not production capacity certification.", "",
             "| Path | Target users | Peak users | Status | RPS | Units/s | p50 ms | p95 ms | p99 ms | Failures | Persisted rows | JDBC executions | Evidence |",
             "| --- | ---: | ---: | --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | --- |"]
    from baobab_cli.services.benchmark_reports import cell
    for row in cells:
        root = Path(row["run"]) if row.get("run") else None
        summary = json.loads((root / "summary.json").read_text()) if root and (root / "summary.json").exists() else {}
        evidence = json.loads((root / "call-evidence.json").read_text()) if root and (root / "call-evidence.json").exists() else {}
        displayed_status = row["status"]
        logfile = root / "locust.log" if root else None
        if logfile and logfile.exists() and "Not all users finished their tasks" in logfile.read_text(encoding="utf-8", errors="replace"):
            displayed_status += " (incomplete: forced stop)"
        elif summary and summary.get("users_completed_iteration") is None:
            displayed_status += " (client coverage unmeasured)"
        values = [row["path"], row["users"], summary.get("peak_users"), displayed_status,
                  summary.get("requests_per_second"), summary.get("successful_units_per_second"),
                  summary.get("p50_ms"), summary.get("p95_ms"), summary.get("p99_ms"), summary.get("failures"),
                  evidence.get("persisted_rows"), evidence.get("sql_delta", {}).get("executionAttempts"),
                  f"[{root.name}]({root.name}/benchmark.md)" if root else row.get("error")]
        # Evidence links are relative to the parent directory, not this matrix subdirectory.
        if root:
            values[-1] = f"[{root.name}](../{root.name}/benchmark.md)"
        lines.append("| " + " | ".join(cell(v) for v in values) + " |")
    lines += ["", "## Guarantees and interpretation", "",
              "Compare inserts with inserts, insert+update with insert+update, reads with reads, and dispatches with dispatches. SQL single versus batch keeps the same "
              "skipped guarantees and row count per call. REST uses one request per row; the other write paths "
              "use the configured batch size per HTTP transaction. Compare --batch-size 1 to isolate the path "
              "rather than HTTP/transaction amortization. Async hooks can finish after the HTTP response.", "",
              "End-to-end latency includes auth, permission checks, transport and queueing. executionNanos excludes "
              "transaction commit and deferred effects; do not call it complete database latency. SQL counters count "
              "JDBC attempts and reported affected rows, including ancillary auth/audit activity; they are not physical "
              "disk writes, and timed-out requests can commit after their client gives up.", ""]
    for path in dict.fromkeys(row["path"] for row in cells):
        contract = next(row for row in cells if row["path"] == path).get("contract", PATHS.get(path))
        if contract is None:
            continue
        lines += [f"### {path}", "", f"Unit: {contract['unit']}. Preserves: {contract['preserves']}.", "",
                  f"Bypasses: {contract['bypasses']}.", ""]
    (destination / "comparison.md").write_text("\n".join(lines), encoding="utf-8")
