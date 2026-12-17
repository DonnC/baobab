---
name: baobab-testing
description: Test and diagnose Baobab. Use when writing tests for an app, running regressions, debugging a failed start, build, sign-in, migration or save, reading logs, checking readiness, or running load tests and benchmarks.
---

# Baobab testing and diagnosis

## Run tests

```bash
baobab down
baobab test run            # Java and CLI regressions on isolated H2
baobab test run --portals  # Also installed Angular portals in a browser
baobab test cli            # CLI only
```

`baobab setup` also runs backend tests. Run tests before committing; `baobab dev` skips them.

Direct, for one test:

```bash
./mvnw -pl baobab-server -am test -Dtest=MyTest -Dsurefire.failIfNoSpecifiedTests=false
baobab-cli/.venv/bin/python -m unittest discover -s baobab-cli/tests -t baobab-cli -v
```

On Windows the interpreter is `baobab-cli/.venv/Scripts/python.exe`. Tests that need a Unix shell or Docker are skipped where those are missing, so a skip is not a pass.

## Test an app

Tests live in `src/test/java`. App poms include `spring-boot-starter-test` and test-scoped H2.

Plain unit tests suit document classes. See `ProjectTimesheetDocumentTest` in the Task app.

For rules, cover:

- The invalid case, as well as the valid one.
- Each entry path that must enforce the rule: REST, service, job.
- Permissions: a user without the role gets 403.
- Tenant isolation: another tenant's record is not reachable.
- Record scope: outside the scope answers 404.
- Conflict: a stale `version` gets 409.

Integration tests in `baobab-server` use `@SpringBootTest` with `@ActiveProfiles("test")`. They use the test app (`com.baobab.testapp` and `src/test/resources/test-workspace`), never an example app. **The `test` profile enables development actor sign-in**, so requests can carry `X-Baobab-Actor`, and an anonymous request is treated as a user. To test real anonymous behaviour, set `baobab.security.development-actor-auth-enabled=false`.

For HTTP, prefer Spring's `RestTestClient` (`@AutoConfigureRestTestClient` beside `@AutoConfigureMockMvc`); `AppEndpointFeaturesTest` shows it.

Generated code is rewritten, so do not test its internals.

For portals: `baobab portal test --app APP --name NAME`, `baobab portal e2e --app APP --name NAME`, `baobab portal sdk-test`.

For packaging: `baobab release verify --target PATH --portal APP/PORTAL` tests deployed artifacts on a separate database, never production records. `baobab test upgrade` runs prepare, rehearse, apply, accept and restore on an owned PostgreSQL 16 container, including damaging changes that must be refused. It needs Docker.

## Diagnose

Start with state, then logs.

```bash
baobab status
baobab doctor
```

In a clone:

```bash
tail -n 80 .baobab/logs/build.out.log
tail -n 80 .baobab/logs/engine.out.log
tail -n 80 .baobab/logs/desk.out.log
curl --fail http://127.0.0.1:8080/actuator/health/readiness
```

On Windows PowerShell, use `Get-Content FILE -Tail 80` and `Invoke-RestMethod`. A log may not exist until its phase runs.

On a server:

```bash
baobab status --check
baobab logs --lines 200
curl --fail http://127.0.0.1:8081/baobab/actuator/health/readiness
```

Then Desk: type an error's code (`BB-90`) or paste its reference (`7K4M2Q`, `ISS-…`) into search to explain and trace it, or `GET /api/trace?reference=`; **Exception Log** for server errors, **Background Job** for job failures, **System Metric** for timings.

| Symptom | Check |
| --- | --- |
| Missing server JAR | `baobab setup`, then `baobab up --no-setup`. Keep the database |
| Port occupied | Find its owner and stop it through that application |
| Build fails with a locked JAR on Windows | `baobab down` first |
| Desk absent | Check Desk readiness and `desk.out.log`, not only engine status |
| First Desk build times out | `baobab up --no-setup --timeout 1200` |
| Sign-in rejected | Email, password, workspace, and source or packaged mode |
| 401 | No or expired credentials, or missing `X-Baobab-Tenant` for that tenant |
| 403 on a cookie request | Cross-site, or no `X-Baobab-Tenant` on a state change |
| 403 elsewhere | No permission. Check `RolePermission` |
| 404 for a record that exists | Record scope, wrong tenant, or using id in place of name |
| App beans not loading | Class outside `package_name`, or the app is not enabled |
| New field not saved | Hand-added Java field; use `putDataValue` or regenerate |
| New Java not running | Generated source is not hot-loaded; rebuild or use `baobab dev` |
| Authoring refused | Runtime is in `live` mode, or the document is a core document |
| Files not written after authoring | No app manifest for the module; see the log warning |
| Startup refused | Enabled app's dependency missing or disabled |
| Migration refused on update | Edited history or a non-additive operation; see `baobab-documents` |
| Maintenance mode stuck | An upgrade is unfinished. Finish `accept`, or restore from the snapshot |
| Client script change not showing | Five-minute cache, if saved by another path |
| Portal assets 404 | Wrong base href, or the build was not staged |
| Portal signed out on reload | Expected; the SDK keeps the token in memory |
| Realtime silent | Nothing published, permission missing, proxy upgrades, or another server |
| `frm.call` fails | Baobab has no `/api/method`; use `baobab.call_method` |

Do not delete `.baobab/local-db/` or `.baobab/files/` to clear a problem. Set `baobab.schema.skip-unchanged=false` to force schema work when investigating.

Local data: H2 in `.baobab/local-db/`, uploads in `.baobab/files/`, test evidence in `.baobab/test-runs/`.

## Automation end to end

`baobab test automation` starts an isolated H2 server with automation enabled and drives a run only through `baobab rpa` commands, so one check covers the CLI and the server together: registration, duplicate and conflicting business keys, pause, guarded data updates across idle dispatcher passes, stale revisions, bad tokens, resume and stop. A Python SDK worker then claims its run past 300 queued runs of another bot and completes it. `--database postgres` repeats this on an owned PostgreSQL container. It also covers bot search, starting by name, document and polling triggers, and a parent bot fanning out to another bot. `--desk` signs in to the built Desk through its login page and screenshots the automation screens (needs `pip install -e 'baobab-cli[desk-test]'` and `python -m playwright install chromium`). `--live` runs a catalogue split across child bots on books.toscrape.com and a sign-in on the-internet.herokuapp.com, keeping each page's screenshot as File evidence; it needs internet and stays out of CI. `--gui` runs `live-gui-form`, whose step requires `gui`: a headless worker must leave it alone, then a worker started with `environment=["gui"]` fills practice forms in a visible, slowed-down browser. Evidence, including each command and its output (never the token), is in `.baobab/test-runs/<id>/automation-check.json`. Add a step there when you change an `rpa` command or the run lifecycle.

## Load and performance

Load servers use disposable databases: H2 by default, or an owned PostgreSQL container with `--database postgres`. Never point them at business data.

```bash
baobab test load --no-build --users 5 --spawn-rate 2 --duration 30
baobab test report
baobab test benchmark --no-build --paths service-update,sql-update \
  --levels 5 --spawn-rate 2 --duration 30
```

`--no-build` assumes a test-capable backend is already built. Reports keep requested and observed users, workload, database, digests, latencies and failures.

Interpret results honestly:

- Check the generator actually reached the requested concurrency.
- A refused or aborted run is not a capacity result.
- Compare matched workloads and environments only.
- A same-machine generator can be the bottleneck.
- H2 results do not establish PostgreSQL locking, plans or durability.
- Dispatch time is not delivery time.
- Report what a faster path skips: validation, hooks, history, cache.

See `docs/reference/load-testing/README.md` and `docs/reference/load-testing/CALL-PATHS.md`.

For Desk socket checks, the development proxy preserves Host on /baobab-ws so Spring can validate the browser Origin. Do not loosen server origin checks to work around proxy rewriting. A green HTTP status indicator is not proof the STOMP socket connected; verify an actual committed event reaches the browser.
