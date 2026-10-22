# Framework-only release verification — 18 October 2026

## Outcome

The framework starts with no custom apps. Task is a separately built, explicitly installed app; its portal becomes available only after installation. Initial admin and developer/test identities are seeded before Task exists.

| Check | Result |
| --- | --- |
| Java core/server tests | 90 core + 133 server passed |
| CLI regressions | 117 tests: 110 passed on Windows; 7 Linux-only tests skipped there and passed separately in WSL |
| Linux installer failure paths | All 7 passed in Ubuntu WSL |
| Real compiled-only WSL/H2 wizard | Passed, including login, Desk, configured database and zero apps |
| Installed CLI from outside its runtime directory | Passed |
| Optional app source build without a permanent framework POM entry | Passed: Angular portal, core tests and app packaging through a temporary reactor |
| H2 independent-app lifecycle | All 15 checks passed |
| PostgreSQL independent-app lifecycle | All 15 checks passed; owned runtimes stopped and disposable container removed |
| docs.page validation | Passed with external-link checks disabled |

The WSL rehearsal used a new private `/tmp/baobab-wizard-verification.*` installation, Linux Java 17 and Python 3.12. It installed the CLI wheel and compiled framework, not a Git checkout, Maven or Node. It verified the intended `.baobab/data/baobab.mv.db` existed and the unintended fallback `baobabDb.mv.db` did not. Runtime processes were stopped after the wizard checks.

The first additional source-build rehearsal hit an existing 15-second asynchronous audit-unit-test timeout on this host. An unchanged retry passed all 90 core tests and completed the independent app package. The timeout was not relaxed; this is recorded as test flakiness, not omitted from the result.

## What the lifecycle check exercises

1. Set up the compiled framework alone and start it through the CLI.
2. Authenticate, check the empty app registry, serve Desk, and find both initial users.
3. Confirm Task artifacts and its working portal are absent.
4. Install the independent Task ZIP after core has already run. Rehearse and compare before exposing the installed runtime.
5. Serve the app-owned portal and save a Project through the document REST API.
6. Stop and take a matched database/runtime/configuration/files backup.
7. Uninstall: keep artifacts and data, deactivate registration, then boot core successfully.
8. Remove: archive artifacts without dropping business tables.
9. Restore the pre-uninstall snapshot into a new runtime, retain its update epoch, and recover the Project and portal.
10. Stop the owned runtimes; PostgreSQL also removes only its uniquely labelled disposable container.

The fixture is one Project plus the seeded framework records. This is a functional/data-preservation check, **not a load benchmark**. No claim about 1,000/10,000 users, latency, banking suitability or arbitrary app migrations follows from it. Uploaded-file API round trips, external object storage, remote-server systemd permissions, actual Nginx routing and major/data-transforming upgrades are not certified by this run.

## Reproduce on a developer host

Use the CLI virtualenv Python for the script; each step invokes the real CLI commands. Output must be a new disposable directory:

```powershell
baobab-cli/.venv/Scripts/python.exe baobab.py engine build
baobab-cli/.venv/Scripts/python.exe tests/app_lifecycle_smoke.py --server .baobab/packages/20261018/server-release.zip --app .baobab/packages/20261018/task-release-20261018.zip --output .baobab/verification/YOUR-NEW-H2-RUN
baobab-cli/.venv/Scripts/python.exe tests/app_lifecycle_smoke.py --server .baobab/packages/20261018/server-release.zip --app .baobab/packages/20261018/task-release-20261018.zip --output .baobab/verification/YOUR-NEW-PG-RUN --database postgres
```

PostgreSQL requires Docker. The test owns new source, rehearsal and recovery databases; it never accepts a business DB. On this Windows host, PostgreSQL client commands were transported through the owned container because native clients were absent. The CLI, Java runtime, SQL, dump, restore and preservation comparisons remained real. Production operators use their installed PostgreSQL client tools.

Inside Ubuntu, from the developer checkout, with loopback 8081 free:

```bash
bash tests/linux_installer_smoke.sh /absolute/path/baobab-install-20261018.sh /absolute/path/baobab-linux-wizard-20261018.zip
```

This uses public synthetic fixture passwords solely in a fresh disposable test installation. It never installs a default password into a user's runtime. The test retains its private evidence directory and stops the installation afterward.

## Artifact identity

- Framework `server-release.zip`: `06d4d1124794acbc24f4c52b9018bbc7984386ba5cd8adf31de5c7189866ef1f`
- Separate `task-release-20261018.zip`: `35fdbd7710801eab667aa7327a9a9741a3a90fa79ac2b2578ebcb0adf6da1b7f`
- CLI 0.1.5 wheel: `1d2e12e0817648649bf9034cb5478fd7711dba57cf1bab5f19d1f51d5c01abd9`

The CLI wheel's Python sources matched the checked workspace sources byte for byte. The compiled server contained no Task library. The separate app ZIP contained its JAR and portal build, without Java/TypeScript sources or source maps. The outer transfer ZIP has its own companion SHA-256 file; checksums detect corruption, not publisher authenticity.

See [fresh WSL/Linux installation](FRAMEWORK-ONLY-INSTALLATION.md) and [custom app management](CUSTOM-APP-MANAGEMENT.md). Existing deployments must use the supported recovery/update path, not a fresh installer over live data.
