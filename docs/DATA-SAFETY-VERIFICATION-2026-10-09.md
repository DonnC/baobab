# Data-safety verification — 9 October 2026

## What was tested

The CLI drove an earlier **compiled framework + compiled Task app/Angular portal**
through a guarded upgrade to the rebuilt framework. PostgreSQL ran inside a fresh,
UUID-labelled, exclusively owned `postgres:16-alpine` Docker container, published
only on loopback. Source, rehearsal and recovery were separate disposable databases.
No normal H2 runtime, existing PostgreSQL server or organisation data was used.

Native PostgreSQL queries, custom-format `pg_dump` and `pg_restore` were executed
through Docker's client tools because Windows had no installed PostgreSQL clients.
SQL/results were not mocked. The production adapter instead invokes installed
native client tools with passwords in environment variables, never password argv.

Tested PostgreSQL executable: **16.14**; Docker image identity:
`sha256:fff3594bf464bea0f502788874403882d8bbbe618b3250f8649e7e42fd118020`.
Exact compiled package SHA-256 identities:

- Earlier server: `fbaecfb6b34b34dda7d8e2dc44dc41cce06fd0e0a0264562b04766690315bc93`.
- Unchanged Task app/portal: `7aac79e16f588b1fe40803597a4e1cb6730bc113fd6e5d73d64e32fcf1293a9d`.
- Candidate server: `07bdc34e31cb9dfc7f190606a0b53508404894bfa2af1878e40ac688b5da2684`.

The dataset included actual seeded framework users/roles/audit state plus 100
synthetic business rows spanning two organisation identifiers, JSON/nested metadata,
Unicode, binary values, approval flags, FK constraints, sequence values, duplicate
rows and a managed uploaded-file fixture. This is an integrity regression dataset,
not a simulation of 1,000/10,000 simultaneous users.

## Results

Run `f6659a1f-e71f-491c-b2b9-35667651154a` passed all **17 checks** in **651.8 seconds**:

Run `b1c6d3c1-51cb-4fce-856a-df6b43ea6288` repeated all **17 successfully in
591.91 seconds** with built-in local authentication, both credential hashes and
JDBC session/rate-limit infrastructure enabled. Credential rows were included in
the full preservation/recovery comparison, not treated as volatile session state.

Final run `3f42053a-f23b-4f39-a862-a4f8131c13e6` passed **19 checks in 652.39
seconds** with the final CLI implementation. It additionally booted the matched
older recovery package **directly through the CLI using the recovery runtime's own
new DB secrets**, stopped it, and compared protected business fixtures and both
password hashes afterward. No installer wrapper or manually injected password
environment was used. Exact backup equality was checked before that old-package
boot; its earlier admin-audit upsert is a known normal metadata write, not waived
business-data damage.

| Check group | Result |
|---|---|
| Old packaged framework/app boot; both mandatory users seeded | Passed |
| Matched database/artifact/config/media snapshot | Passed |
| Restore to empty rehearsal DB; candidate private boot and unchanged old rows | Passed |
| Rehearsal leaves source untouched | Passed |
| Additive schema/new rows accepted | Passed |
| Edited value, deleted duplicate and lost FK rejected | Passed |
| Restore into nonempty DB refused | Passed |
| Paused-source application and maintenance startup guard | Passed |
| Actual managed service starts behind HTTP gate; data compared before acceptance | Passed |
| Old source rows survive managed restart | Passed |
| Matched old runtime/database restored into new path/DB; exact equality | Passed |
| Recovery leaves upgraded source data untouched | Passed |

The runtime test proves the real HTTP maintenance gate, not only its Java unit test.
Private probes and managed test runtimes were stopped; the owned container was
removed by its exact verified ownership identity afterward. Matched snapshots and
reports remain in the ignored private test-run directory for investigation.

Java regressions: **85 core + 133 server tests**, no failures/errors. Python
regressions: **98 tests** on Ubuntu, no skips; Windows runs the same suite with
**6 Linux-only skips**. Negative unit tests additionally cover failed apply/
managed restart retaining maintenance, recovery without an available original
runtime, raw/destructive/unknown migration rejection, stale/sequential contracts,
backup/password-client handling and canonical row-hash ordering.

## Reproduction

```bash
baobab test upgrade --baseline /path/to/earlier/server-release.zip \
  --candidate /path/to/candidate/server-release.zip \
  --app-package /path/to/earlier/task-release.zip
```

The reproducible test also enables built-in local authentication and shared JDBC
session/rate-limit storage, seeds two fixture password hashes and includes the
credential table in preservation/recovery comparisons. Fixture hashes are confined
to owned disposable databases, never installed into a normal runtime.

Reports are `.baobab/test-runs/upgrade-<UUID>/verification.json` and `verification.md`.
The matched backup is private and contains configuration/secrets; do not publish it.
The exact-source contract can only be used where `release upgrade identity` matches.

## What this does not certify

This does not certify arbitrary app/version combinations, semantic data-changing
migrations, database grants/ownership, external storage, custom scheduler isolation,
business correctness or production load capacity. A trusted app/privileged operator
can bypass framework boundaries with raw SQL; custom side effects/external writers
remain an isolation responsibility. See [the complete guard/recovery boundaries](DATA-SAFE-UPGRADES.md).

The 651.8-second figure includes multiple backups/restores, table-wide integrity
queries through Windows Docker clients and several cold Java boots. It is **not**
request latency or throughput, and cannot be compared with Locust's document/API/
raw-SQL performance matrix. No new load-capacity claim is made by this release.
