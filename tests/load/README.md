# Baobab load testing

Locust runs through the Python CLI. Every run starts its own loopback-only server with a unique, disposable database: H2 memory by default, or a newly owned PostgreSQL Docker container. It never connects to the normal engine, accepts an external host or accepts a database URL. Neither a short H2 nor PostgreSQL smoke establishes production capacity.

## Commands

For lifecycle, direct SQL, batch, read-tier and notification dispatch comparisons, use
[`test benchmark` and the call-path guide](CALL-PATHS.md). It explains preserved/bypassed guarantees,
units, isolation and how to choose a path. The test-load scenarios below remain separate CRUD/security tests.

The [3 October call-path results](RESULTS-2026-10-03.md) record actual 500–10,000-user attempts, batching comparisons, lifecycle audits and failed/incomplete cells. They must not be read as capacity certification. Machine-readable evidence and per-run provenance are included; local raw logs stay in `.baobab/test-runs`.

From the repository root, with Python 3.11+ and Java 17:

```bash
python baobab.py test run
python baobab.py test load --users 5 --spawn-rate 2 --duration 30
python baobab.py test load --no-build --scenario read --users 10 --spawn-rate 2 --duration 60
python baobab.py test load --no-build --scenario mixed --users 10 --spawn-rate 2 --duration 60
python baobab.py test load --no-build --scenario security --users 10 --spawn-rate 2 --duration 60
python baobab.py test load --no-build --database postgres --scenario mixed --users 2 --spawn-rate 2 --duration 15
python baobab.py test report
```

The first load command installs the pinned Locust extra in the CLI environment, builds installed enabled apps and the server, runs backend regressions, starts the isolated server, verifies readiness and its run ID, executes Locust, checks failures and stops the server. No Angular server, Docker or PostgreSQL is required. The reference Task app must be installed for the Project workloads; `python baobab.py setup local` prepares it on a fresh checkout.

Duration excludes setup/startup and must exceed `users / spawn-rate`. `--timeout` controls readiness. Stop the normal stack before rebuilding or use `--no-build`: test and normal servers can coexist because their ports/databases are different.

## Safety

Each run has a UUID, its own database, files and runtime schema. A startup guard rejects unsafe datasource URLs, mixed profiles, ordinary workspace storage and trusted actor authentication **before Spring creates database connections**. Locust verifies `/api/testing/identity` before creating fixtures. That endpoint exists only in the load-test profile and requires authentication. Demo machine credentials are seeded only in the disposable test server.

`--database postgres` requires a running Docker engine and `postgres:16-alpine` (Docker may pull it). It creates `baobab-test-<run UUID>`, publishes PostgreSQL on a random loopback port and uses a run-specific database and random password. It does not use your existing PostgreSQL container or port 5432. Ownership labels are checked before container removal; the startup guard matches the exact run-bound database, port, driver and credentials. `postgres.json` and the manifest record image/version and ownership without the password. H2 needs no Docker.

PostgreSQL runs enable JDBC session and rate-limit stores. Before Locust, a second server checks login on node A and identity on B, persistence across B restart, logout on B invalidating A, and account throttling across nodes with 429/Retry-After. `auth-verification.json` records these checks separately from load measurements. Both spawned servers and the owned database container are stopped, including failed runs. A crash or force-kill can still leave owned resources; inspect the manifest and ownership label before cleanup.

Normal data is retained. Test data disappears when the server stops. Reports and test file artifacts remain under `.baobab/test-runs/<run-id>/`. The runner stops only its spawned server. Force-killing the CLI or an OS crash can prevent cleanup; verify the recorded run ID and process command before stopping an orphan process. This isolates framework storage, not malicious third-party app code that independently accesses external systems.

The Task example app includes `db/changelog/postgresql-bootstrap.xml`, an explicit compatibility prelude executed before its historical updates. Fresh PostgreSQL installs get quoted tables and JSONB storage; the old files/checksums are not rewritten, and their table-existence guards skip legacy initialization. Existing tables/data are not recreated. The core generator now quotes mixed-case table names in PostgreSQL GIN index SQL. Other apps do not automatically inherit this legacy repair; review their authored migrations.

The persistence dialect quotes PostgreSQL document table names, casts JSON parameters to JSONB and binds `Instant` values as UTC offset timestamps. H2 keeps its existing identifier folding and bindings. These distinctions are covered by regression tests and the live PostgreSQL smoke, not emulated solely through H2 compatibility mode.

## Workloads

| Scenario | Checks |
| --- | --- |
| read | Per-user fixture, bounded list response, nonempty fixture read, cleanup |
| mixed | Unique create/read/update, read-after-write, delete and confirmed absence; credential/tenant denial |
| security | Other tenant's fixture must not be visible; wrong secrets must return 401 |

Expected negative-security responses are explicitly successful; unexpectedly accepted requests fail the run. HTTP/semantic failures, user exceptions and zero-iteration runs produce a nonzero exit. HTTP requests use 5-second connect and 10-second read timeouts. Workloads live in `baobab-cli/src/baobab_cli/services/locustfile.py`; preserve the identity guard when extending them.

## Reports and limitations

Every started test-server run, including a failed startup or failed workload, writes `benchmark.md` alongside `run.json`, `summary.json` (when available), `server.log`, Locust CSVs and `report.html`. `.baobab/test-runs/comparison.md` collects runs, including failures. `test report` regenerates both kinds of report, including older runs; absent historical measurements stay **not measured**, not zero.

The manifest records UTC start time, requested users/ramp/duration, scenario, optional `--label`, platform, logical CPU count, total host RAM when available, Java/Python/Locust versions, Git revision and dirty state, JAR and Locust workload SHA-256 digests, JVM launcher arguments, authentication path, think time and pinned pool settings (maximum 10, minimum 2, connection wait timeout 30 seconds). The digests identify the backend and workload even in a dirty checkout. Startup and load subprocess elapsed times are separate from the requested load duration; load elapsed includes Locust startup and shutdown.

The authoritative final summary records observed peak Locust users, completed workload iterations, exceptions, request/failure counts, RPS and p50/p95/p99. Each HTTP operation has its own counts, RPS, mean and percentiles. Successful API writes count successful POST/PUT/PATCH/DELETE requests, including fixture creation/deletion; **they are not physical DB write counts**. The Markdown report derives successful API writes per second over Locust's statistics window. That window differs from the requested duration and subprocess elapsed time. Authentication last-used updates, audit writes and child-table persistence require separate server/DB instrumentation. An unreached target concurrency gets a report warning; don't describe it as a successful 500-user benchmark merely because 500 was requested.

These are closed-loop users with 50–200 ms randomized think time, not a guaranteed arrival rate. Machine auth includes BCrypt verification, role lookup and last-used updates. Generator/server host contention limits interpretation. Measurements currently include ramp-up, per-user fixtures, workload and cleanup, not a separately isolated steady-state window. A passing workload is a correctness check, not a latency/throughput acceptance threshold. JVM GC pauses, process CPU, SQL timing, pool waits and notification delivery latency remain uninstrumented; endpoint latency identifies investigation targets, not the cause of a bottleneck.

## Benchmark levels and comparison protocol

The following are **planned steady CRUD/security test levels, not measured capacity**. They refer to the test-load scenarios, not the separate call-path matrix. Call-path observations are documented with their different auth, fixture and duration settings. Run a smoke first, inspect RAM/CPU and generator saturation, then increase load deliberately. Do not start 10,000 users as the default onboarding command.

| Target users | Spawn rate per second | Requested duration | Current evidence |
| ---: | ---: | ---: | --- |
| 500 | 25 | 180 s | Not run |
| 1,000 | 50 | 300 s | Not run |
| 2,000 | 50 | 300 s | Not run |
| 5,000 | 100 | 600 s | Not run |
| 10,000 | 100 | 900 s | Not run |

For example, after building the intended backend:

```bash
python baobab.py test load --no-build --scenario mixed --users 500 --spawn-rate 25 --duration 180 --label baseline
python baobab.py test load --no-build --scenario mixed --users 1000 --spawn-rate 50 --duration 300 --label baseline
python baobab.py test load --no-build --scenario mixed --users 2000 --spawn-rate 50 --duration 300 --label baseline
python baobab.py test load --no-build --scenario mixed --users 5000 --spawn-rate 100 --duration 600 --label baseline
python baobab.py test load --no-build --scenario mixed --users 10000 --spawn-rate 100 --duration 900 --label baseline
python baobab.py test report
```

Repeat separately for `read` and `security`. Use at least three comparable runs per candidate after warm-up, including a longer soak. Set workload-specific failure, p95/p99, throughput and resource limits **before** the acceptance run; the current CLI checks correctness, not these SLOs. Keep rejected/failed runs in the evidence. Random fixtures and tenant choice mean these runs are not a fixed, production-sized dataset; record any larger fixture design separately.

To evaluate an optimization, measure an explicitly identified baseline build, document the actual code/config change, build the candidate, then repeat the same commands with `--label after-<change>`. Labels are descriptions, not proof that code is optimized. Keep hardware, JVM limits, auth, pool, DB, fixture size, users, ramp, duration and background traffic comparable. Compare per-operation p95/p99, request rate, successful writes and failures rather than an aggregate average alone. The comparison table intentionally makes no automatic speedup claim across unlike runs.

| Execution path | Built-in workload status | Required comparison evidence |
| --- | --- | --- |
| Generic framework document API | Implemented | CRUD correctness, tenant/security checks and end-to-end timing |
| Optimized versus unoptimized framework build | Separate labelled runs supported | Build digest and documented change; same workload and guarantees |
| Framework API backed by direct DB access | Implemented in test benchmark | Same HTTP auth/tenant; call-path guide declares lifecycle differences and row validation |
| Framework notification path versus direct publisher | Dispatch comparison implemented | Same payload/publisher; local events differ; recipient delivery remains unmeasured |

Do not expose a raw SQL or notification bypass endpoint in the normal server to obtain a benchmark. Comparative probes belong in a dedicated test-only fixture/app and must pass the same isolation/identity guard. Publish a faster reduced-guarantee path as such, not as an equivalent safe replacement. The [call-path guide](CALL-PATHS.md) documents the implemented probes and the conditions needed to interpret their measurements.

Progress from a correctness smoke to steady traffic, stress/spike and soak with explicit acceptance thresholds. Not supplied yet: distributed generators, lost-update/contention checks, file/job/WebSocket traffic or restore drills. Never redirect this runner to an existing PostgreSQL database. Select `--database postgres` for real PostgreSQL semantics; H2 PostgreSQL mode does not reproduce PostgreSQL locks, plans, JSON operators or durability. Repeated-node startup, failover and high-concurrency authentication require additional stress/soak evidence.

## Local verification

Verified on Windows with Python 3.11.9 and Locust 2.46.6, using disposable H2 servers:

| Scenario | Users | Requested duration | Requests | Completed iterations | Failures |
| --- | ---: | ---: | ---: | ---: | ---: |
| read | 5 | 15 s | 261 | 123 | 0 |
| mixed | 5 | 20 s | 285 | 30 | 0 |
| security | 5 | 15 s | 139 | 62 | 0 |
| mixed | 20 | 30 s | 1,122 | 118 | 0 |
| final rebuilt smoke | 2 | 15 s | 204 | 22 | 0 |

All runs reported zero user exceptions and stopped their owned server. Normal H2 database file hashes were unchanged across the security and higher-concurrency runs. The CI smoke is configured for Windows/Linux but its remote execution has not been verified here. These are short functional/concurrency runs, not sustained load, soak, security certification or PostgreSQL benchmarks.

### Benchmark reporting verification on 3 October 2026

The rebuilt backend passed 187 Java tests (79 core, 18 Task app, 90 server), including generic-API admin protection and bootstrap replay preserving the example account. CLI regressions passed 25 tests, including failed-run documentation and missing historical measurements.

The `documented-baseline` mixed run used five requested/observed users, spawn rate 2/s, requested duration 20 s, disposable H2, Basic machine authentication, an eight-logical-CPU Windows host and approximately 16 GB RAM. Java was Temurin 17.0.20.1, Python 3.11.9 and Locust 2.46.6. The generator and server shared a host with other development processes; this is not a controlled capacity baseline. JVM heap limits were not explicitly pinned.

| Requests | CRUD cycles | Successful API writes | Request rate | API write rate | p50 | p95 | p99 | Failures |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 303 | 32 | 106 | 16.10/s | 5.63/s | 230 ms | 470 ms | 1,200 ms | 0 |

Create p95 was 1,300 ms and invalid-credential denial p95 was 810 ms; these are investigation targets, not proof of DB or authentication bottlenecks. There were zero user exceptions. The owned server stopped, and SHA-256 hashes of both normal H2 files remained unchanged. Raw evidence and build/workload digests are in `.baobab/test-runs/c90d62b7-ef40-493f-849c-f2f655025114/`. No 500–10,000-user, direct-DB, notification-delivery or optimized-versus-unoptimized performance claim is established by this run.

### PostgreSQL and authentication verification on 3 October 2026

The final rebuilt backend passed 200 Java tests (81 core, 18 Task app, 101 server), and all 29 CLI tests passed. The Angular development build passed. Seven browser authentication tests passed in Chrome headless shell 154.0.8037.92 with a clean command exit; see [browser verification](../../site-docs/docs/AUTHENTICATION.md#browser-test-command) for setup and scope.

Both mixed scenarios below used two requested/observed users, spawn rate 2/s, requested duration 15 seconds and the same JAR/workload digests. They ran sequentially on the same eight-logical-CPU, approximately 16 GB Windows development host, sharing it with other processes. Machine Basic authentication is included in the measured workload; PostgreSQL Bearer/shared-session checks run separately before load. No warm-up-controlled, repeated or steady-state speed comparison is established.

| Database | Requests | CRUD cycles | Successful API writes | RPS | API writes per second | p50 | p95 | p99 | Failures |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| PostgreSQL 16.14 | 150 | 16 | 52 | 12.84 | 4.45 | 130 ms | 240 ms | 370 ms | 0 |
| H2 memory regression | 204 | 22 | 70 | 15.84 | 5.44 | 98 ms | 190 ms | 220 ms | 0 |

Both had zero user exceptions. PostgreSQL's live HTTP probe passed login on A resolving on B, session persistence after B restart, logout on B revoking A, and shared account throttling with 429/Retry-After. The two replica launches, primary server and owned PostgreSQL container all stopped. The H2 server also stopped. The normal H2 file hashes were unchanged and the user's original PostgreSQL container remained running.

Evidence: `.baobab/test-runs/b0faefbb-f0d1-4c4a-a943-8467076c10f7/` for PostgreSQL, including `auth-verification.json`, and `.baobab/test-runs/d1be685e-d662-49de-8b46-318fef38f48c/` for H2. Three earlier failed PostgreSQL startups remain documented: the datasource guard wiring, legacy Task migration and unquoted runtime query failures. The final build fixes those paths; failed runs were not deleted from the comparison table.

These runs verify orchestration, correctness and cross-node authentication behavior. They do not certify 500–10,000-user capacity, failover under load, simultaneous fresh-node schema initialization, sustained authentication throughput, a full browser/live-server E2E flow or production security. The workload's remaining direct-DB/notification comparisons, distributed generators, contention tests and soak acceptance gates still apply.
