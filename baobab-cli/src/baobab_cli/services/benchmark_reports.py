"""Human-readable evidence from measured runs, including failed runs and missing comparisons."""
from __future__ import annotations

import json
from pathlib import Path


def cell(value) -> str:
    if value is None:
        return "not measured"
    if isinstance(value, float):
        return f"{value:.2f}"
    return str(value).replace("|", "\\|").replace("\r", " ").replace("\n", " ")


def read_summary(root: Path) -> dict:
    path = root / "summary.json"
    summary = json.loads(path.read_text(encoding="utf-8")) if path.exists() else {}
    if summary.get("requests", 0) > 0 and summary.get("successful_api_writes") is not None and summary.get("requests_per_second") is not None:
        summary["successful_api_writes_per_second"] = (
            summary["successful_api_writes"] * summary["requests_per_second"] / summary["requests"])
    return summary


def write_benchmark_report(root: Path, manifest: dict) -> Path:
    summary = read_summary(root)
    lines = ["# Baobab benchmark results", "",
             "This report describes one disposable database run. It is not a production capacity claim.", "",
             "## Run configuration", "", "| Setting | Value |", "| --- | --- |"]
    for key in ("status", "error", "benchmark_label", "scenario", "users", "spawn_rate", "duration_seconds",
                "started_at_utc", "startup_seconds", "load_elapsed_seconds", "server_stopped", "database", "requested_database", "postgres_stopped", "postgres", "authentication_verification",
                "platform", "logical_cpus", "host_memory_bytes", "python", "locust", "java_version",
                "java_options", "git_revision", "git_dirty", "jar_sha256", "workload_sha256", "pool_maximum", "pool_minimum",
                "pool_connection_timeout_ms", "execution_path", "authentication", "think_time_seconds",
                "batch_size", "call_contract", "fixture", "heap_max_mb", "server_threads_max", "server_accept_count", "memory_preflight", "memory_startup_preflight"):
        lines.append(f"| {key} | {cell(manifest.get(key))} |")
    lines += ["", "## Measured workload", "", "| Measurement | Value |", "| --- | --- |"]
    for key in ("requests", "failures", "completed_iterations", "user_exceptions", "peak_users",
                "successful_api_writes", "successful_api_writes_per_second", "requests_per_second", "p50_ms", "p95_ms", "p99_ms",
                "successful_units", "unit", "successful_units_per_second", "statistics_window_seconds", "seconds_at_target", "execution_mean_ms", "resource_abort",
                "users_started", "users_completed_iteration", "forced_stop", "abandoned_iterations", "peak_in_flight_requests", "coverage_status"):
        lines.append(f"| {key} | {cell(summary.get(key))} |")
    if summary.get("peak_users") is not None and summary["peak_users"] < manifest.get("users", 0):
        lines += ["", "WARNING: target concurrency was not reached; do not claim this as a run at the requested user count."]
    elif summary.get("peak_users") is None:
        lines += ["", "Target concurrency is unverified because observed peak users were not measured."]
    logfile = root / "locust.log"
    if logfile.exists() and "Not all users finished their tasks" in logfile.read_text(encoding="utf-8", errors="replace"):
        lines += ["", "WARNING: Locust forcibly stopped unfinished tasks. The workload is incomplete, even if "
                  "the historical run status or HTTP failure count says passed/zero. Do not certify the requested client count."]
    if manifest.get("scenario") == "calls" and summary.get("users_completed_iteration") is None:
        lines += ["", "Client completion coverage was not recorded by this historical workload version. Peak users counts "
                  "spawned greenlets, not proof that every client completed a request."]
    lines += ["", "## Operations", "",
              "| Method | Operation | Requests | Failures | RPS | Mean ms | p50 ms | p95 ms | p99 ms |",
              "| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |"]
    for operation in summary.get("operations", []):
        lines.append("| " + " | ".join(cell(operation.get(key)) for key in
            ("method", "name", "requests", "failures", "requests_per_second", "mean_ms", "p50_ms", "p95_ms", "p99_ms")) + " |")
    if manifest.get("scenario") == "calls":
        evidence_path = root / "call-evidence.json"
        evidence = json.loads(evidence_path.read_text()) if evidence_path.exists() else {}
        lines += ["", "## Database and process evidence", "", "| Measurement | Value |", "| --- | --- |"]
        for key in ("persisted_rows", "malformed_rows", "updated_rows", "audit_versions", "sql_delta"):
            lines.append(f"| {key} | {cell(evidence.get(key))} |")
        sample_path = root / "resources.json"
        samples = json.loads(sample_path.read_text()) if sample_path.exists() else []
        for key in ("server_cpu_percent", "generator_cpu_percent", "server_rss_bytes", "generator_rss_bytes"):
            lines.append(f"| peak_{key} | {cell(max((s[key] for s in samples), default=None))} |")
        lines += ["", "CPU is psutil process percent (100% is one logical core). One-second samples can miss short peaks. "
                  "RPS/latency include ramp-up; seconds_at_target records observed dwell and can include drain. "
                  "execution_mean_ms is an in-method sample, excludes commit/deferred effects, and is not a complete DB timer.", "",
                  "The row count is independently queried from each tenant after workload drain. JDBC attempts include "
                  "evidence queries/auth/audit and are not physical disk writes. Dispatch units are acknowledged publisher calls, "
                  "not browser delivery or durability. See call-evidence.json and resources.json.", ""]
    lines += ["", "## Interpretation and missing evidence", "",
              ("Successful API writes count successful benchmark POST requests; batch and insert+update calls can perform multiple mutations. "
               if manifest.get("scenario") == "calls" else
               "Successful API writes count successful POST/PUT/PATCH/DELETE requests, including fixture setup and cleanup. ") +
              "Physical database writes, audit writes and authentication last-used updates are not measured by that counter.", "",
              "Write throughput is derived from successful API writes over the same statistics window used by Locust's RPS. "
              "RPS uses that window, not the requested CLI duration or subprocess elapsed time.", "",
              ("Requests include ramp-up and drain; CLI login, read fixture setup and cache warming are outside these statistics. "
               if manifest.get("scenario") == "calls" else
               "Requests include ramp-up, fixture setup, negative security checks and cleanup. ") + "Percentiles are end-to-end HTTP latency, "
              "not isolated database time. The single-process generator and server share the host; generator saturation can limit throughput.", "",
              "A passing run verifies the workload checks, not a performance SLO. JVM GC pauses, DB query plans, pool waits, " +
              ("and notification delivery latency are not measured here. Process CPU/RSS samples are recorded separately. "
               if manifest.get("scenario") == "calls" else
               "server CPU and notification delivery latency are not measured here. ") +
              "Slow operations identify investigation targets, not proven causes.", "",
              "| Comparison path | Evidence |", "| --- | --- |",
              "| Normal framework document API | Measured only if this run contains workload results |",
              "| Optimized versus unoptimized build | Compare separately labelled runs with matching configuration and documented code changes |",
              "| API backed by direct DB access | " + ("Measured call path: " + cell(manifest.get("execution_path")) if manifest.get("scenario") == "calls" else "Not measured by this workload; use test benchmark") + " |",
              "| Framework notifications versus direct delivery | " + ("Dispatch only, not delivery; compare notify-service and notify-direct matrix cells" if manifest.get("scenario") == "calls" else "Not measured by this workload; use test benchmark") + " |", "",
              "A direct-access comparison must document which authorization, tenant, validation, hook, audit, "
              "transaction and delivery guarantees it preserves or bypasses. Faster paths with fewer guarantees are not equivalent replacements.", "",
              "Raw evidence: `run.json`, `summary.json`, Locust CSVs, `report.html` and `server.log` (where available).", ""]
    target = root / "benchmark.md"
    target.write_text("\n".join(lines), encoding="utf-8")
    return target


def write_comparison_report(runs_root: Path, destination: Path) -> Path:
    lines = ["# Baobab benchmark comparison", "",
             "Measured runs are listed without treating different workloads or builds as equivalent. No automatic speedup "
             "claim is made. Match hardware, build changes, DB, heap, auth, fixture size, concurrency, ramp and duration before drawing conclusions.", "",
             "| Run | Label | Status | Scenario | Target users | Peak users | Seconds | Requests | Failures | API writes | RPS | p95 ms | p99 ms | JAR SHA256 |",
             "| --- | --- | --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | --- |"]
    for path in sorted(runs_root.glob("*/run.json")):
        manifest = json.loads(path.read_text(encoding="utf-8"))
        summary = read_summary(path.parent)
        values = [path.parent.name, manifest.get("benchmark_label"), manifest.get("status"), manifest.get("scenario"),
                  manifest.get("users"), summary.get("peak_users"), manifest.get("duration_seconds"), summary.get("requests"),
                  summary.get("failures"), summary.get("successful_api_writes"), summary.get("requests_per_second"),
                  summary.get("p95_ms"), summary.get("p99_ms"), manifest.get("jar_sha256")]
        lines.append("| " + " | ".join(cell(value) for value in values) + " |")
    lines += ["", "Missing measurements in older or failed runs remain `not measured`; they are never converted to zero. "
              "See each run's benchmark.md for configuration, per-operation latency and limitations.", ""]
    destination.parent.mkdir(parents=True, exist_ok=True)
    destination.write_text("\n".join(lines), encoding="utf-8")
    return destination
