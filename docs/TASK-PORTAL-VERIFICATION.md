# Task Operations portal — verification record

Verified on 2026-10-05 through the Baobab Python CLI, on Windows with JDK 17, Node 24 and headless Edge. This is a functional example, **not** production-capacity certification.

## What a user gets

An independent Angular 20 + Tailwind v4 application shipped inside the Task app and hosted at `http://127.0.0.1:8080/task-portal/`. It imports the framework-owned `@baobab/portal-sdk` package rather than a copied API client. It has a delivery overview, searchable/filterable work queue, project views, related checklist context, editable tasks and task creation. It uses the same Baobab accounts and document permissions as the backend; it is not a Desk customization or an iframe. The main Spring server serves the portal; no separate portal process is needed in deployment.

Three demo projects and eighteen tasks were added to the normal local workspace through the opt-in CLI seeder. Existing records were preserved. Regression tests do **not** use that workspace database.

After the verified rebuild, `python baobab.py up --no-setup` restored the normal engine and Desk. A second `portal seed-demo task operations` run created **0 projects and 0 tasks**, confirming idempotence against the actual local API, not only a mocked fixture.

## Reproduce through the CLI

From repository root:

```powershell
python baobab.py up
python baobab.py portal seed-demo task operations
python baobab.py engine stop  # Windows: release the running JAR before packaging
python baobab.py test run
python baobab.py portal e2e task operations
python baobab.py app package task --output .baobab/packages/baobab-task-portal.zip
python baobab.py up --no-setup
python baobab.py status
```

The seeder prompts for a password. A fresh local example account is `developer@baobab.local` / `developer-secret`, tenant `default`; configured or changed credentials take precedence. Seeding adds demo data and is not itself a test. Repeating it preserves edits and avoids duplicate demo projects/tasks.

`test run` builds/stages installed portals, runs Java tests with disposable H2 databases, runs CLI and shared SDK regressions, then runs the Angular browser unit tests. `portal e2e` uses the verified server JAR, starts a separate loopback server on a random port with a new in-memory H2 database, checks its unique test-run identity before writing synthetic records, exercises the UI in a real headless browser, and always stops its owned server. It never points at port 8080 or `.baobab/local-db`.

Results, build provenance, server/browser logs and screenshots are retained in `.baobab/test-runs/<run-id>/`, including failures. `portal-e2e.json` records server cleanup; `browser-results.json` records successful browser checks and observed request durations.

## Shared SDK, Tailwind and main-server hosting verification

The updated `python baobab.py test run` passed on 2026-10-05: **227 Java**, **48 CLI**, **4 browser-client/compatibility** and **9 Angular** checks. The CLI suite also passed separately after adding the generated developer-guide assertions. New-portal checks confirm a shared SDK dependency, Tailwind/PostCSS setup and no API-client source copy. Reconfiguration preserves app scripts, other dependencies, custom PostCSS plugins and CSS, without duplicate imports.

The Task portal imports `@baobab/portal-sdk` version 0.1.0 from the single framework package. Inspection confirmed its installed npm dependency is a junction to repository-root `baobab-portal-sdk`, and the lockfile records `link: true`. Tailwind **4.3.3** is lockfile-resolved and compiled locally. Current initial bundle: **347.37 kB raw / 93.03 kB estimated transfer**, not network throughput. The new JS entry is `main-RALVBJKK.js`; CSS is `styles-6FRQ5HMW.css`.

Main-server hosting was explicitly checked: after `python baobab.py engine stop`, `http://127.0.0.1:8080/task-portal/` no longer served the portal. `python baobab.py portal dev task operations` refused to start with a clear “running Baobab backend” message. This does not prevent a developer from using Angular tooling independently; it makes the supported workflow and deployed hosting model explicit. No separate portal process runs in deployment; the Angular Desk on local port 4200 is development tooling.

Updated browser run **`8dce4ac5-8f23-4ba6-8800-f4db4f0323af`** passed using its own fresh H2 database. It repeated login/search/checklist-preserving update/create/logout/mobile checks, and verified the compiled responsive Tailwind grid has four desktop columns and two mobile columns. Desktop/mobile screenshots were visually inspected. The owned test server stopped (`server_stopped: true`); normal workspace data was not used by the tests.

The CLI-created `.baobab/packages/task-portal-shared-sdk-tailwind.zip` was inspected: **107 entries**, Tailwind PostCSS configuration included, a dependency declaration for the framework SDK, **zero copied API clients/SDK source directories and zero dependency caches**. `python baobab.py up --no-setup` then restored the normal engine and Desk successfully. The hosted portal is again available on the main server's port 8080; no portal dev server was started.

Observed HTTP durations for this one synthetic session: overview **14–43 ms** (six reads), queue **16–50 ms** (six reads), full task fetches **16 ms / 43 ms**, lifecycle status update **74 ms** (one request), lifecycle task creation **30 ms** (one request). The footer reported 43 ms refresh / 79 ms save including client-side handling. These are not controlled comparisons with the earlier run, p95 measurements, or high-load capacity evidence. Full request records, screenshots and provenance are retained in `.baobab/test-runs/8dce4ac5-8f23-4ba6-8800-f4db4f0323af/`.

## Initial example verification (before shared SDK/Tailwind migration)

The historical results below are retained for comparison; their build-size and archive-entry counts do not describe the newer bundle.

`python baobab.py test run` completed successfully on 2026-10-05:

- Java: **227 passed** — core 83, Task app 24, server 120; zero failures/errors/skips.
- CLI: **46 passed**, including owned test-server identity/cleanup, repeatable seeding, dependency/build ordering, staging and archive pruning.
- Angular: **9 passed** in headless Edge, covering login boundary, accurate totals, safe interpolation, lifecycle API selection, read-only behaviour, logout cleanup, timestamps and accessible selector names.
- Production frontend build: **341.76 kB raw**, **91.46 kB estimated transfer** for initial JS/CSS. This is a build-size estimate, not observed network throughput.
- CLI app package inspection: **104 entries**, zero dependency-cache entries, zero `.env` or source-map entries. Angular source, lockfile, browser workflow, manifest, compiled index/main bundle and Task read-model source were present.

### Real browser workflow

`python baobab.py portal e2e task operations` passed with run ID `f1fc6911-5aa8-4600-a121-83f76490e270`. The report confirms `server_stopped: true`. Desktop and 390px mobile screenshots were visually inspected; the mobile page had no horizontal overflow and sign-out remained usable.

- Login and all-tenant totals matched independent API reads.
- Search returned the selected task. Saving its status preserved both existing checklist children.
- Creating a task retained its project, priority, timestamps and creator attribution.
- Totals moved from 18 tasks / 3 delivered / 2 overdue to 19 tasks / 4 delivered / 1 overdue.
- Logout removed workspace records from the rendered DOM; a new mobile login succeeded. No JavaScript page errors were recorded.

Artifacts: `.baobab/test-runs/f1fc6911-5aa8-4600-a121-83f76490e270/` contains `portal-e2e.json`, `browser-results.json`, server/browser logs and `portal-desktop.png`, `portal-queue.png`, `portal-mobile-login.png`, `portal-mobile.png`. These ignored local artifacts are retained for inspection, not committed as portable benchmark evidence.

Observed browser HTTP durations in **one synthetic H2 session**:

| Action | Observed elapsed time | Meaning |
|---|---|---|
| Overview projection | 20–55 ms across six reads | Whole-tenant totals, not full-document loading. |
| Queue projection | 20–108 ms across six reads | Bounded projected records and filtered count. |
| Full task fetch | 24 ms and 68 ms | Two different document fetches; includes document response. |
| Status update | 42 ms, one request | Lifecycle API write; checklist preservation independently verified. |
| Create task | 28 ms, one request | Lifecycle API insert with relationship and attribution. |

These are browser-measured request durations, not server-only execution times or a like-for-like speed comparison. The footer's 183 ms refresh / 46 ms save included additional client-side request/response handling. There was no competing load, no raw-SQL write test, and too few samples to describe tail latency. The complete per-request list is in `browser-results.json`.

## Guarantees and trade-offs

| User action | What runs | What this demonstrates |
|---|---|---|
| Open overview or search a queue | Task-owned SQL read projection | Accurate tenant-wide counts, bounded pages, parameterized filters and a tenant-safe project join. Both Task and Project read permissions are required. |
| Open a task | Framework document fetch | Full document data and related checklist context. |
| Edit or create a task | Framework document REST API | Server permission checks, hydration, validation, persistence and configured lifecycle hooks; relationships and record attribution are retained. No direct SQL writes. |
| Sign in or out | Framework authentication API | Uniform extensible user identity; bearer token held in memory, logout revokes the server session and removes displayed records. |
| Ship the app | CLI portal build and app package | Source, own dependency lockfile, manifest and compiled assets travel with the app; dependency caches are excluded. |

The projection is an explicit **read optimization**, not a replacement for the document lifecycle. It avoids loading every full document to calculate totals. It also does not run full-document hydration or future custom per-record policies automatically. This example deliberately grants a tenant-wide internal operations view; a customer self-service or KYC portal needs additional ownership, file and domain authorization controls.

Task version history is not automatically promised: it depends on document metadata. A generic status update also does not imply the Task service's separate business `complete` command or its custom notification was invoked. The example explains these boundaries in its “See how it works” view.

## Problems caught during verification

The first browser attempt exposed an ambiguous accessible name on a wrapped status selector. Explicit accessible labels now cover the task and new-task selectors, with an Angular regression test.

A subsequent attempt exposed a framework bug when updating a task that already had children: relation hydration returned generic rows for a typed checklist collection. The shared persistence code now respects the declared child-document collection type. A new HTTP integration regression creates two children, updates only the parent's status, and verifies that both children survive. The browser workflow independently verifies the persisted result through the document API.

Failed attempts were retained, and their temporary servers were stopped. One Angular launch attempt failed because the restricted process environment could not start Edge's GPU process; the normal headless run succeeded without changing Windows security settings.

The full Java regression suite also passed before Windows rejected repackaging a JAR still open in the normal running engine. The tracked engine was stopped through the CLI before rebuilding. Tests do not automatically interrupt a user's normal server; on Windows, stop it explicitly before a server rebuild and start it again afterward.

## Performance interpretation

The portal footer reports elapsed HTTP time for a parallel overview/queue refresh and the most recent document save. The browser report records individual request durations. These are single-session observations: different payloads and different amounts of work, not a controlled SQL-versus-lifecycle benchmark.

No 500-, 1,000-, 5,000- or 10,000-user load was performed for this portal. Do not extrapolate capacity, p95 latency, external-client throughput, PostgreSQL performance, or production readiness from these functional checks. Use the existing isolated Locust CLI matrix for controlled call-path comparisons, then add representative portal scenarios and document the workload, database, concurrency, latency distribution, failures and retained lifecycle guarantees.

Project cards and the creation picker intentionally show at most 100 recent projects. Queues use 25-row pages. Database-enforced customer ownership, public uploads, approval rules, KYC retention, multi-node portal deployment/rollback and service consolidation remain adoption work, not implied features of this example.
