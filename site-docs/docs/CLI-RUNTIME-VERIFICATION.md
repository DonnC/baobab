# Directory-aware CLI verification

CLI version: 0.1.1. This changes Python runtime operations and documentation;
framework and Task application JARs/frontend builds are unchanged.

## Implemented behavior

- `start`, `stop`, `restart`, `status`, `logs`, `app list` and `app install` discover
  the nearest workspace/runtime, including when invoked from nested directories.
- `--target` permits explicit selection. Unknown directories fail closed rather
  than using a workspace guessed from the CLI installation path.
- `.baobab/operator.json` stores the port, manager and systemd unit. Successful
  CLI-owned start remembers an explicitly supplied port; later operations reuse it.
- Source workspaces retain local development behavior; compiled runtimes do not
  build source packages. Source-only operations reject runtime directories.
- systemd management is explicit: unit WorkingDirectory and executable JAR are
  checked, starts/restarts validate artifacts, and denied service operations never
  fall back to a second Java process. Operator permissions must be delegated.
- Source and advanced release commands remain available. Advanced runtime release
  lifecycle/install commands respect saved ownership; server/app replacement guards
  reject active configured systemd units.

## Automated regression checks

`python baobab.py test cli`: **69 tests passed**, including 13 new operator tests.
Tests cover nearest-root detection, explicit targets, source/runtime dispatch,
saved ports, failed-start configuration preservation, invalid settings, local logs,
compiled app installation, rejection before stopping on malformed packages, unit
ownership and permission failure without Java fallback. systemd is mocked: no
actual Linux service manager was available in this Windows verification.

The initial test-first run failed before the operator module existed. One later
fixture assertion needed Windows short-path/real-path normalization; correcting
the assertion did not weaken runtime validation. Final regression runs passed.

## Installed-wheel runtime check

Installed the non-editable wheel in a separate venv at
`.baobab/release-check/operator-cli-20261005`, without shell activation. Put its
Scripts directory on the test process PATH, changed into the compiled runtime at
`.baobab/release-check/linux-test-20261005`, and exercised:

```bash
baobab runtime configure --port 8082
baobab app list
baobab app install /absolute/path/to/task-release.zip --no-restart
baobab start
baobab status
baobab logs --lines 3
baobab restart
baobab release status --target .
baobab stop
baobab status
```

Installation, startup, persisted port reuse, log output and restart passed. Strict
route checks after restart returned readiness/Desk/portal 200 and anonymous document
API 401. The runtime used its own H2 memory database, not the existing operational
database. The earlier packaged browser verification remains applicable to the
unchanged Java/Angular artifacts; see the Linux release verification record.

The first Windows stop attempt exceeded the existing 20-second shutdown timeout and
correctly retained the PID record. A subsequent read-only process check found that
the process had exited; retrying `baobab stop` safely cleared the stale record. This
is a retained failure/recovery observation, not a claim that the entire first command
sequence passed uninterrupted. Linux shutdown/systemd behavior still needs validation
on the target host. No broader process was killed and no shutdown guard was removed.

The initial pip invocation raced an unfinished fresh-venv creation; retrying after
venv completion installed successfully. The installed check used Typer 0.27.2,
while the developer regression environment used Typer 0.26.7.

These are functional operator checks, not load/capacity benchmarks. The existing
runtime on port 8081 was not restarted or altered by this check. Temporary test
services were stopped; databases/files and previous release bundles were preserved.

See [Linux deployment](./FRAMEWORK-ONLY-INSTALLATION.md) for PATH setup, service-account
creation, configuration, systemd permissions and operational acceptance checks.
