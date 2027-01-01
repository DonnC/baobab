---
name: baobab-testing
description: Test and diagnose Baobab. Use when writing tests for an app, running regressions, debugging a failed start, build, sign-in, migration or save, reading logs, checking readiness, or or checking an app's tests.
---

# Baobab testing and diagnosis

## Run tests

```bash
./mvnw test                                    # Framework and CLI, on isolated H2 (apps are not in the root build)
./mvnw -pl baobab-cli test                     # The CLI only
./mvnw -pl baobab-server -am test -Dtest=MyTest -Dsurefire.failIfNoSpecifiedTests=false
(cd desk && npx ng test --watch=false)         # Desk
(cd baobab-apps/baobab-expenses && ../../mvnw test)   # One app
```

`baobab up` skips tests; run them before committing. Set `BAOBAB_IMPORT_TEST_URL` (with `_USERNAME` and `_PASSWORD`) to a throwaway PostgreSQL database to run the PostgreSQL tests too, including backup and restore through the CLI; they need `psql` and `pg_dump`. Tests that need a Unix shell, PostgreSQL or a browser are skipped where those are missing, so a skip is not a pass.

`DocsCurrentTest` in `baobab-cli` fails when a command or a public `Baobab` method is missing from the skills.

## Test an app

Tests live in `src/test/java`. App POMs depend on `baobab-test` (test scope); `baobab app create` adds it with `AppStartsTest`, and `up` moves its version with the pin.

`@BaobabAppTest` starts a real server once per test run: the app found from its `baobab-app.json` (`package_name` scanned), in-memory H2, folders under `target/baobab-test`, `127.0.0.1` only, profile `baobab-test`. Inject `BaobabTestClient`: `asAdmin()`, `as(email)`, `inWorkspace(tenant)`, then `get/post/put/delete(path[, json])` returning `ResultActions`. It signs in with `X-Baobab-Actor`, allowed only in that profile. See `TaskApiTest` in the Task app and docs `/build/testing`.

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

For portals: `npm test` in the portal's folder. `baobab up` builds it and refuses a build made for the wrong base href.

## Persona assessments

Codex launchers read `.agents/persona-runs.md` and `.agents/persona-models.json`: explicit model/effort, no inherited
conversation, Sol medium by default, and Astra only for an authorized targeted escalation.

The framework clone's eleven assessment definitions in `.claude/agents/` run **individually**, following `.claude/persona-guide.md`.
Choose the persona matching the question; do not launch the whole set. Use a small scenario ledger with expected/actual
results, role and evidence, distinguishing pass, fail, blocked and not tested. Use real restricted-user sessions for
business journeys; setup actor headers do not prove session enforcement. Keep browser/API/isolated/source-only evidence
separate, and preserve services already running. Each run writes new private artifacts and a timestamped report; security
and database personas use their private indexes. A finding is a proposal for a fix, not permission to implement one.
See `CONTRIBUTING.md` (Tester personas) for the inventory and `.claude/persona-guide.md` for reporting and budget rules.

## Diagnose

Start with state, then logs.

```bash
baobab status
baobab doctor
```

In a clone:

```bash
baobab logs -n 200             # The server's latest entries, stack traces kept with their entry
baobab logs task -f            # One app's entries, followed
baobab logs -l warn            # Warnings and errors only
baobab logs --desk             # Desk's dev server, with up --desk-dev
tail -n 80 .baobab/logs/build.out.log
curl --fail http://127.0.0.1:8080/actuator/health/readiness
```

Any command takes `--debug` for the full error. On a server: `docker compose logs baobab --tail 200`.

Then Desk: type an error's code (`BB-90`) or paste its reference (`7K4M2Q`, `ISS-…`) into search to explain and trace it, or `GET /api/trace?reference=`; **Exception Log** for server errors, **Background Job** for job failures, **System Metric** for timings.

| Symptom | Check |
| --- | --- |
| Build failed | The lines `up` printed, then `.baobab/logs/build.out.log`. Keep the database |
| Port occupied | Find its owner and stop it through that application |
| Build fails with a locked JAR on Windows | `baobab down` first |
| Desk absent | `baobab status`, then `baobab logs -l warn`; with `--desk-dev`, `baobab logs --desk` |
| Sign-in rejected | Email, password and workspace |
| 401 | No or expired credentials, or missing `X-Baobab-Tenant` for that tenant |
| 403 on a cookie request | Cross-site, or no `X-Baobab-Tenant` on a state change |
| 403 elsewhere | No permission. Check `RolePermission` |
| 404 for a record that exists | Record scope, wrong tenant, or using id in place of name |
| App beans not loading | Class outside `package_name`, or the app is not installed (`baobab app list`) |
| New field not saved | Hand-added Java field; use `putDataValue` or regenerate |
| New Java not running | Generated source is not hot-loaded; `baobab up` or `up --watch` |
| Authoring refused | Runtime is in `live` mode, or the document is a core document |
| Files not written after authoring | No app manifest for the module; see the log warning |
| Startup refused | An installed app's dependency is missing or out of range, or two apps bring different versions of a library |
| Migration refused at start | Edited history; add a new file instead (`baobab-documents`) |
| Client script change not showing | Five-minute cache, if saved by another path |
| Portal assets 404 | Wrong base href, or `baobab up` has not built it yet |
| Portal signed out on reload | Expected; the SDK keeps the token in memory |
| Realtime silent | Nothing published, permission missing, proxy upgrades, or another server |
| `frm.call` fails | Baobab has no `/api/method`; use `baobab.call_method` |

Do not delete `.baobab/local-db/` or `.baobab/files/` to clear a problem. Set `baobab.schema.skip-unchanged=false` to force schema work when investigating.

Local data: H2 in `.baobab/local-db/`, uploads in `.baobab/files/`.

## Realtime

For Desk socket checks, the development proxy preserves Host on /baobab-ws so Spring can validate the browser Origin. Do not loosen server origin checks to work around proxy rewriting. A green HTTP status indicator is not proof the STOMP socket connected; verify an actual committed event reaches the browser.
