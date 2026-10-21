# Guarded upgrades and matched recovery

Baobab now has a **fail-closed PostgreSQL upgrade path**, not a promise that arbitrary
versions, third-party code or migrations can never damage data. An existing runtime
cannot be replaced with ordinary `release setup`/`release install`. The guarded path
backs up the matched installation, proves restoration, boots the candidate against
a separate database, compares existing data, and only then permits live application.

This is deliberately an **additive-only first implementation**. It is suitable for
changes that preserve old data, column definitions and constraints while adding
new tables, columns or rows. Existing-value transformations, renamed/removed
columns, rewritten migration history, raw-SQL migrations and destructive migrations
are refused. H2 upgrades are refused; H2 remains useful for fresh local installs/tests.
Do not bypass a refusal by deleting a maintenance marker or replacing JARs manually.

Use CLI 0.1.7 or newer for PostgreSQL probes and rehearsals. Version 0.1.6 can lose SELECT output with `psql` 14, and rehearsal copies must not inherit the live systemd sudo setting. See the [tested client/server combinations and CLI-only update](RELEASE-2026-10-20.md#cli-017-postgresql-compatibility-correction); updating this CLI does not itself migrate the database or replace the framework.

## What is protected

- A matched backup contains the PostgreSQL custom-format dump, current framework
  and all app/portal artifacts, managed configuration/secrets and local media files.
- SHA-256 inventories detect changed artifacts/files and a changed backup.
- PostgreSQL probes hash every permanent user-table row, including duplicate counts,
  using stable column ordering. Users, credentials, roles, permissions, tenant data,
  document contents, audit/version rows and the Liquibase ledger are included.
- Old column types/defaults/nullability and constraints must survive. Naming-sequence
  values cannot go backwards. New columns are projected out when comparing old rows.
- Session/rate-limit/lock tables and `databasechangeloglock` are transient exceptions;
  their rows are not an organisation-data preservation claim.
- HTTP and the framework job worker remain gated while the maintenance marker exists.
  Only GET/HEAD readiness is available. Normal CLI start/restart is refused until
  acceptance. Acceptance boots the actual managed service while gated and compares
  its database again before removing that gate.

Unchanged administrator and installed-app records are no longer saved again on
every boot. The editable example user and administrator-edited permissions remain
user-owned. Fresh installs still seed `admin@baobab.local` and `developer@baobab.local`.
An unhealthy protected administrator may still be repaired by startup; the upgrade
comparison will detect that change and refuse approval rather than silently waive it.

## Boundaries you must understand

This is not a sandbox for trusted custom Java, raw SQL or privileged administrators.
The CLI does not control your reverse proxy, other microservices, database writers,
custom scheduled jobs, notifications or third-party integrations. Pause/disconnect
them and isolate the rehearsal's external side effects. Confirmation flags are
operator attestations, not automatic isolation. Test-only overrides disable the
framework job worker, but not arbitrary custom schedulers.

The current snapshot adapter supports **managed local files only**, no symlinks,
external file roots or object storage. The managed `production.properties` and
`secrets.json` must describe the real datasource. Do not use conflicting service
environment/Java/Spring overrides or custom datasource routing. A separate adapter
is needed for multi-database, external storage and specialised backup setups.

The initial comparison does not certify triggers, functions, views, PostgreSQL
roles/ACLs, indexes, performance or business correctness. The dump carries ownership
and grant definitions, but scratch/recovery restoration intentionally uses
`--no-owner --no-privileges`: a DBA must reinstate and verify recovery ownership and
grants before cutover. These limitations are not a blanket production-data guarantee.

Use a single-host canonical JDBC URL and an explicit database name containing only
ASCII letters/numbers, underscores, dots or hyphens. Encoded/ambiguous names, URL
credentials/fragments, multiple hosts and routing query options are refused so JDBC
and PostgreSQL client tools cannot silently inspect different databases. Only a
single standard `sslmode` option is supported by this adapter.

Changes to an existing app's persisted catalog values (for example its app version)
are also rejected by the strict existing-row policy. Portal/artifact changes that
leave those values unchanged can be tested through this path. A reviewed semantic
transformation policy is still needed before supporting such catalog/data changes;
there is intentionally no `--force` shortcut.

## Receive an update and establish its supported path

1. Receive the compiled ZIP(s), checksums, release notes and a reviewed upgrade
   contract from the trusted publisher. Verify the outer archive and inner
   `SHA256SUMS` as in the installation guide. Never run the fresh installer over an
   existing runtime. Keep the installed operator CLI current before upgrading.
2. Read the release's supported starting combinations and required intermediate
   releases. Semver alone cannot decide compatibility. The contract binds the exact
   framework **and every installed app**, the next sequential epoch and exact package
   bytes. A major leap is not automatically supported. Rehearse and accept each
   published intermediate contract independently.
3. Print the current identity as the service user:

   ```bash
   cd /srv/baobab
   baobab release upgrade identity --target /srv/baobab
   ```

A contract is explicit release evidence, not something the installer guesses. Its
initial format is below. Replace the example identifiers with reviewed real values;
manually inventing a contract does **not** prove an upgrade is supported. Checksums
bind bytes but are not signatures or publisher authentication.

```json
{
  "format": "baobab-upgrade-v1",
  "policy": "additive-only",
  "side_effects": "isolated",
  "source": "<identity fingerprint for the supported starting installation>",
  "from_epoch": 0,
  "to_epoch": 1,
  "targets": [{"kind": "server", "sha256": "<64 lowercase hexadecimal digits>"}]
}
```

Framework-only: target the server ZIP; keep all app identities in the source identity.
App-only: target its app ZIP; the framework must already implement the maintenance
gate. Portal-only: publish the owning **compiled app ZIP** containing that frontend
build; do not copy loose frontend files over a checksummed release. Coordinated
changes include both server and app targets/packages. The rehearsal uses that complete
combination. An unsupported combination or data-transforming update stops here.

## Preflight and maintenance

Use Java 17+, Python 3.10+, the updated CLI and PostgreSQL client tools (`psql`,
`pg_dump`, `pg_restore`) compatible with your server. Tools/DBs are not installed
automatically. Allow enough disk for the backup, rehearsal runtime and database,
and retain an independent off-host backup. Use a database role that can inspect and
dump every permanent user table and sequence; incomplete visibility is refused.

Have the DBA provision **empty separate databases** for rehearsal/recovery. Names
must start with `baobab_rehearsal_` / `baobab_recovery_`; neither may have the source
database name, even on another hostname. Credentials are prompted privately or read
from the indicated environment variable, never passed as password command arguments.

Put Nginx/upstream routing into maintenance, stop Baobab, pause all integration
writers/schedulers, and disconnect database pools. The CLI checks that no other
database clients remain, but cannot prevent an outside service reconnecting later.

```bash
cd /srv/baobab
baobab stop
```

Have the administrator create a private, service-user-owned parent directory such
as `/srv/baobab-upgrades`; the chosen snapshot directory must **not exist** and must
be outside `/srv/baobab`. Run the following commands as the Baobab service user.

## Backup, rehearse, apply, accept

```bash
baobab release upgrade prepare --target /srv/baobab \
  --contract /srv/releases/upgrade-contract.json \
  --package /srv/releases/server-release.zip \
  --snapshot /srv/baobab-upgrades/step-001 --writers-paused

baobab release upgrade rehearse --snapshot /srv/baobab-upgrades/step-001 \
  --scratch-url jdbc:postgresql://localhost:5432/baobab_rehearsal_step001 \
  --scratch-user baobab --side-effects-isolated

baobab release upgrade apply --target /srv/baobab \
  --snapshot /srv/baobab-upgrades/step-001 --writers-paused

baobab release upgrade accept --target /srv/baobab \
  --snapshot /srv/baobab-upgrades/step-001 --writers-paused
```

Repeat `--package` when the contract includes multiple packages. Scratch passwords
may be supplied via `BAOBAB_UPGRADE_SCRATCH_PASSWORD`; do not paste them into shell
history. `prepare` requires the runtime stopped and checks that files/data did not
change during capture. `rehearse` restores the backup to the empty scratch DB,
compares it exactly, installs candidates in a copied runtime and privately boots
them. `apply` rechecks the untouched source, applies only the rehearsed bytes,
privately boots against the paused source and leaves maintenance active. `accept`
starts the real configured CLI/systemd service, proves its gate and data comparison,
then removes the marker. It does not release your proxy or external writers.

Inspect `upgrade.json`, readiness and private logs, perform application/portal/login
and business acceptance checks, then explicitly release Nginx and external writers.
Retain the matched snapshot and scratch evidence until your retention policy allows
their disposal. Reports/backups/config contain sensitive data; do not publish them.

If rehearsal fails, live artifacts/data have not been applied. Keep evidence and use
a new snapshot plus an empty scratch DB after resolving the cause. If apply or
accept fails, maintenance remains active. **Live migration effects are not
automatically undone**: reverting a JAR alone is not database rollback.

## Matched recovery, without overwriting live data

Keep proxy/external writers paused. Have the DBA provision an empty recovery DB and
choose a new runtime directory. The matched snapshot works even if the original
runtime directory is lost.

```bash
baobab release upgrade restore --snapshot /srv/baobab-upgrades/step-001 \
  --target /srv/baobab-recovered-step001 \
  --recovery-url jdbc:postgresql://localhost:5432/baobab_recovery_step001 \
  --recovery-user baobab
```

Recovery restores the old database and compares it exactly, restores matched old
JARs/apps/portals/config/media, relocates managed paths and stores the new password
privately. It leaves the recovered runtime stopped, CLI-managed, with a provisional
8082 port and `/baobab` mount. Configure your real port/manager, restore/verify grants,
start and perform isolated acceptance checks, then deliberately switch proxy/service
routing. Neither the upgraded source database nor its files are overwritten.

Direct CLI startup loads the **selected runtime's** managed secrets file, not a
wrapper hardcoded to the original installation. The earlier framework may still
perform its own normal startup audit writes (including its old admin upsert);
exact backup equality is verified before recovery boot, while business/credential
integrity and operational acceptance must also be checked after boot.

Recovery returns to the **backup point**. Any writes permitted after that point
require reconciliation before cutover; this is why all writers remain paused until
upgrade acceptance. Do not describe this as zero-loss rollback after live traffic.

## Reproduce the regression test

On a developer host with Docker running and built compiled packages:

```bash
baobab test upgrade --baseline /path/to/old-server-release.zip \
  --candidate /path/to/new-server-release.zip \
  --app-package /path/to/task-release.zip
```

This owns a fresh PostgreSQL 16 container and creates only its own source/rehearsal/
recovery databases. It exercises actual PostgreSQL dump/restore, packaged Java boot,
matched snapshots, populated multi-tenant fixture data, unchanged seeded users,
additive changes, rejected value/duplicate/constraint damage, gated apply/accept and
matched recovery. Only client transport uses Docker's PostgreSQL tools; query results
are not mocked. Reports are written under `.baobab/test-runs/upgrade-*/verification.*`.
Owned test Java processes and the owned container are stopped afterward. There is
no test option that connects to your production database.

This is separate from Locust's 500/1,000/5,000/10,000-user performance benchmarks.
Passing integrity regressions says nothing about peak concurrency or throughput.
See [the dated verification record](DATA-SAFETY-VERIFICATION-2026-10-09.md) for measured
scope, exact tested package identities and results.
