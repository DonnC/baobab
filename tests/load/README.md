# Baobab load testing

This directory provides a small JMeter read baseline and a plan for rigorous testing. The baseline is not a capacity claim, does not test Angular rendering and does not prove security or data integrity. Use only a disposable environment you are authorized to test.

## Run the baseline

Install Apache JMeter separately, then start Baobab with `python baobab.py`. The default baseline targets loopback and authenticates the demo machine client in `tenant-alpha`. Never use demo credentials or local actor trust for a public environment.

```bash
jmeter -n -t tests/load/document-read.jmx -Jusers=5 -Jramp_seconds=10 -Jduration_seconds=60 -l .baobab/load-results/read.jtl -e -o .baobab/load-results/read-report
```

Create `.baobab/load-results` first. Use a fresh result filename and an empty/new report directory for each run. Windows can use `jmeter.bat` with the same arguments. Connection settings are `-Jhost`, `-Jport`, `-Jprotocol`, `-Jtenant`, `-Jdocument_type` and `-Jpage_size`. Machine credentials are read from `BAOBAB_LOAD_CLIENT_ID` and `BAOBAB_LOAD_CLIENT_SECRET` environment variables, falling back to the **local-only** seeded credentials. Keep real secrets out of command history and committed files.

The plan asserts HTTP 200 and a JSON list with no more than the requested page size. It includes authentication, role resolution and database work; it is not just a health check. Populate a representative dataset separately: an empty list is valid but is not a meaningful data-volume benchmark. Requests are closed-loop virtual users with a short randomized think time, not a promised constant arrival rate. Record actual requests per second.

Current verification: XML parsing passed and the corresponding machine-authenticated document API was smoke-tested. The plan itself has not been executed in JMeter; no capacity result is available.

Run heavy workloads in non-GUI mode and avoid heavy listeners, following [Apache's guidance](https://jmeter.apache.org/usermanual/best-practices.html). The load generator should eventually run on another machine so generator CPU does not compete with the server. Keep H2 only for a functional smoke check; repeat on the target PostgreSQL version with representative row counts, indexes and files.

## Workload matrix

| Scenario | What to vary | Required correctness check |
|---|---|---|
| Read baseline | 1, 10, 50 and then justified higher users; cold/warm cache; small and large datasets | List schema, bounds, tenant ownership, stable pagination and correct filters |
| Mixed CRUD | A stated read/create/update/delete ratio; unique per-user document names | Correlate created identity, re-read changed values, verify deletion and relations |
| Contended writes | Many users updating one document or allocating one naming sequence | No duplicate names or lost updates; explicit optimistic-concurrency conflict semantics |
| Security under load | Multiple tenants/roles, disabled clients, bad secrets, forbidden files and subscriptions | Expected 401/403 and zero leaked rows/fields/events; negative tests cannot silently succeed |
| Lifecycle and jobs | Slow/failing hooks, rollback, retries, queue saturation and multiple workers | No effects from rollback; no duplicate claims; required audit exists; bounded queue behavior |
| File traffic | Small/large uploads, concurrent reads, permission changes | Content checksum, authorization and size limits; no attachment orphaning |
| Stress and spike | Gradual increase to saturation, abrupt burst, then return to baseline | Errors are controlled; service recovers without restart, corruption or unbounded backlog |
| Soak | Several hours at a sustainable measured rate | Stable memory, connection count, threads, disk and queue depth |
| Recovery | Backup during writes, clean-target restore, server restart/failure | Counts, checksums, relations, app/schema version compatibility and measured restore time |

CRUD, file, job and negative-security plans are future additions; the supplied `.jmx` does not cover them. Some scenarios deliberately expose unresolved framework contracts, especially optimistic locking, filter parsing, file/subscription authorization and job claiming. Fix correctness failures before interpreting latency as success.

## Measurement and acceptance

Capture revision, OS/JDK/Node/database versions, hardware, database size, app versions, pool settings, authentication lane and every JMeter parameter. Record p50/p95/p99, throughput, timeouts and HTTP/semantic failures, server CPU/heap/GC, DB locks/slow queries, pool wait/active connections and executor/queue depth. Define acceptance thresholds from the intended internal workload before each experiment; do not invent a universal users-per-second target.

Suggested progression: a 1-user correctness smoke test, a small baseline, realistic steady-state traffic, stress/spike, then soak and restore drills. Keep results and reports out of Git under `.baobab`. A successful baseline only establishes that this path works under the recorded conditions.
