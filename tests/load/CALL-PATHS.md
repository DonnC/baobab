# Baobab call path benchmarks

This suite separates lifecycle cost from genuine lower-level optimizations. Direct SQL is not a cheaper implementation of `document.save()` unless the caller also handles the guarantees it skips.

## Commands

```bash
# Eight paths, five users, fresh database per cell.
python baobab.py test benchmark
# Equal rows per call, including REST.
python baobab.py test benchmark --no-build --paths rest,service,db-save,db-append,sql-single,sql-batch --levels 500 --duration 60
# Same ten rows/transaction: isolate JDBC batching.
python baobab.py test benchmark --no-build --paths sql-single,sql-batch --batch-size 10 --levels 500,1000,2000,5000,10000 --spawn-rate 500 --duration 90 --repetitions 3
# Verify final status and service audit records.
python baobab.py test benchmark --no-build --paths service-update,db-update,sql-update --levels 500 --duration 60
# Same scalar response after different fetch work.
python baobab.py test benchmark --no-build --paths read-service,read-db,read-value,read-sql --levels 500 --duration 60
# Dispatch cost, NOT subscriber delivery.
python baobab.py test benchmark --no-build --paths notify-service,notify-direct --levels 500 --duration 60
# Fresh owned PostgreSQL Docker database, never business data.
python baobab.py test benchmark --no-build --database postgres --paths service-update,sql-update --levels 5 --duration 30
```

The first cell builds and runs backend tests unless `--no-build` is supplied. Remaining cells use the same JAR. Every cell owns a new server/database. Startup isolation guards run before datasource initialization. The reference Task app must be installed. Bypass endpoints and JDBC instrumentation are absent in normal profiles. They accept no arbitrary SQL, target host, DB URL or payload-supplied actor/tenant.

Levels accept 1–10,000 simulated users. Duration must exceed maximum users/spawn-rate. Heavy load is opt-in. Failed cells are retained and the matrix exits nonzero if any fail. Workload failures do not discard subsequent cells; setup/build failures before a run exists stop the matrix. Interrupts preserve completed-cell reports. Inspect resources before requesting a long matrix.

Before load, the runner requires available RAM for a conservative 128 KiB per requested client plus a 512 MiB reserve. This is a planning estimate, not a measured per-user allocation. The generator also samples free RAM and aborts with retained evidence below the reserve. Refused or aborted cells are not capacity results; rerun on a dedicated host with sufficient memory. This guard affects benchmark runs, not the normal application.

Startup also budgets 384 MiB for H2 or 768 MiB for PostgreSQL's temporary two-node auth verification. The sampled guard is best-effort host protection, not an OS memory sandbox. A process can allocate between samples; use a dedicated host for stress testing.

## Contracts and developer choices

Every HTTP path authenticates and establishes trusted tenant context. Writes require Project CREATE; insert-and-update additionally requires WRITE. Reads require READ. Ordinary low-level app code does not automatically gain these checks: the test wrapper deliberately preserves them.

| Path | Performs | Deliberately omits | Choose when |
| --- | --- | --- | --- |
| rest | Generic REST normalization, lifecycle, formatting | Nothing intentionally | Desk/external clients |
| service | GenericDocumentService delegates to typed service; naming/defaults, validation stages, hooks, persistence, configured audit/cache | Controller normalization, attachment rebinding, response formatting | Internal business operations; instance save helpers also enter the service lifecycle |
| db-save | Metadata physical/JSON storage, tenant enforcement, update-then-insert, delta engine, related flush | Service naming/defaults, validation, hooks, audit/cache | Caller explicitly owns skipped lifecycle effects |
| db-append | Metadata insert for a known-new row, tenant enforcement | Update probe, delta engine, related flush, service lifecycle | Controlled append/import, caller-prepared system fields; not upsert |
| sql-single | Fixed bound INSERT, caller system fields, explicit tenant, transaction | Metadata, lifecycle, cache, related processing | Privileged schema-coupled integration |
| sql-batch | Same SQL, rows and guarantees, JDBC batch | Same omissions as single SQL | Bulk operations preserving the chosen lower-level contract |
| service-update | Insert then service save, status Done, one transaction | Controller processing | Changes requiring hooks/history |
| db-update | Insert then metadata save, same final status | Service hooks, audit/cache | Caller-managed coherence/history |
| sql-update | INSERT then tenant/id-bound UPDATE | Metadata, lifecycle, audit/cache | Schema-coupled maintenance with explicit effects |
| read-service | Warmed service/cache document fetch, returns name | Full REST formatting | Repeated service reads |
| read-db | Full uncached metadata hydration, returns name | Service cache/adapter selection | Logic needing a DB document directly |
| read-value | Metadata SELECT of project_name | Full hydration/relations | Narrow checks/views |
| read-sql | Bound tenant/name single-column SELECT | Metadata/document contracts | Narrow schema-coupled queries |
| notify-service | RealtimeService validation/shaping, shared publisher, local events/listeners | Document persistence/lifecycle | Framework notifications needing extension listeners |
| notify-direct | Same payload and publisher, called directly | Service validation/defaults/events/listeners | Caller-owned message/side-effect contract |

Lifecycle stages do not imply that every app has an expensive validator. Project has an asynchronous activity hook. Its track_changes audit creates Version rows for changes to existing documents, not first inserts. Service-update independently verifies one audit row per fixture. Plain insert results do not establish update-audit cost.

Insert-and-update performs **two mutations per row unit**, not two requests. Unique rows avoid contention: lost-update, conflict, optimistic-lock and deadlock behavior remain separate workloads.

The direct update changes status only. It does not reconstruct modified timestamps, actor/version changes, cache invalidation or audit records. Same business status is not identical system metadata; these are explicit reduced-guarantee comparisons.

## Fair comparisons

Use batch-size 1 against REST, which always creates one row/request. Larger internal batches amortize HTTP, permissions and transactions. Compare SQL single versus batch at the same size. Keep insert and insert-and-update groups separate.

Internal write fixtures have preassigned UUID/name/system fields; REST starts from business fields and lets the lifecycle assign identity. Preassigned identity can trigger an old-document lookup for change tracking even on a new row, while a fresh identity-less create can avoid it. REST versus service is therefore not a pure controller-overhead measurement. Leave new-document identity generation to the lifecycle unless predetermined identity is needed. Metadata/raw paths require caller-supplied defaults/system fields.

Read cells preseed ten fixtures per tenant and warm service caches. They measure a small hot working set, not cold reads, large lists, relation expansion or production table size. Some deliberately hydrate a whole document to return the same scalar. A value cannot replace a document needed for business logic.

Two pre-issued Bearer sessions, one per tenant, isolate the paths from login hashing. Every request still authenticates and checks permissions. Concurrent clients share two identities: this is **not 10,000 unique sessions or a login storm**. The separate test-load Basic workload includes BCrypt cost.

The matrix pins a 1,024 MiB heap cap, Hikari max 10/min 2/30-second wait, Tomcat max 200 threads/accept count 1,000. Closed-loop users think 50–200 ms; request timeouts are 5-second connect/10-second read. Generator/server share the development host. RPS/percentiles include ramp/drain, not an isolated steady-state window. Manifests record configuration and JAR/workload digests. Repetitions rotate order but do not control other host activity or establish statistical significance.

## Evidence and interpretation

Per-run evidence includes configuration, summary, Markdown, Locust CSVs/HTML, server log, process samples and database checks when those stages complete. Matrices add matrix.json and comparison.md. Missing measurements remain unknown. Requested users, observed peak and approximate time at target are distinct.

New runs require every requested client to complete at least one verified iteration and reject Locust's explicit forced-stop warning. Normal greenlet shutdown alone does not prove abandonment. `peak_in_flight_requests` counts active task wrappers, not simultaneous database transactions or wire connections. Coverage is a minimum correctness check, not a sustained-concurrency guarantee. Older runs without coverage instrumentation retain their original status and an explicit report warning; no historical result is silently upgraded.

See the [measured 3 October results](RESULTS-2026-10-03.md), including failed/incomplete stress cells and the limits of their comparison.

HTTP latency includes auth, permissions, transport, queueing, commit and response processing. Unit throughput differs from RPS. Persisted rows, final status, malformed system fields and Project audit counts are queried independently after drain. Timed-out calls may commit: mismatches fail rather than hiding evidence.

JDBC counters count attempts, batches and reported affected rows, including audit/auth work and evidence queries. They are not disk writes, statement durations, plans, round trips or rollback-aware counts; SUCCESS_NO_INFO cannot supply affected rows. One-second CPU/RSS samples can miss peaks; 100% process CPU is one core. In-method timing starts after the outer transaction begins, so it excludes that connection acquisition/pool wait, commit and deferred effects. Dispatch has no subscribers and proves no delivery, retries, durability or fan-out capacity.

- Extra db-save executions versus append can reflect the update probe; append-only requires known-new rows.
- Fewer queries on warmed service reads support a cache-hit explanation for this dataset. Bypass writes still risk stale caches.
- Service-update versus SQL-update includes audit/hooks that SQL omits; removing them changes the contract.
- High generator CPU or an unreached target can limit measurement. Use distributed generators before claiming capacity.
- High latency beyond thread/pool capacity may be queueing, but these counters do not prove pool waits. Use profiling, pool telemetry and PostgreSQL plans/lock views for attribution.

This is a representative, extensible matrix, not every custom app call. Add relation, attachment, queue, durable-delivery and contention fixtures when relevant; retain isolation guards. Low-level access is developer freedom, not a promise to reconstruct deliberately skipped effects.
