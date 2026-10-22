# Task Operations — an app-shipped Angular portal

A focused delivery workspace demonstrating a **separate Angular + Tailwind application** shipped with the Baobab Task app and hosted by Baobab's main Spring server. It is not a Desk theme, iframe, public Web Form, or a customer-isolation/security certification. Deployment requires no additional Angular/Node portal process.

## Run

From the Baobab repository root, with the supported JDK/Node prerequisites installed:

```powershell
python baobab.py up
```

Setup installs the example Task app if needed, installs missing locked portal dependencies, builds/stages its assets **before** Java packaging, verifies the backend and Desk, and starts the loopback stack. Open `http://127.0.0.1:8080/task-portal/`. Ports: backend/hosted portal 8080, Desk 4200, optional portal dev server 4300.

On a newly seeded **local** workspace, the example login is `developer@baobab.local` / `developer-secret`, tenant `default`. This development-only fallback uses the seeded example credential; an existing account may have been changed. There is no default admin password. Use your configured authentication provider outside local testing.

```powershell
python baobab.py portal seed-demo task operations
```

The CLI prompts privately for the password (or reads `BAOBAB_PORTAL_PASSWORD`). Seeding is opt-in, loopback-only and goes through authenticated document APIs. It adds three clearly named demo projects and eighteen tasks covering delivery, blocked dependencies, overdue work and completed work. Re-running preserves existing records, including edits to demo records; it does not reset dates, delete data or overwrite changes. This command intentionally adds example data to the selected local workspace—it is **not** a regression test.

## What to try

- Overview: totals cover **all tenant tasks**, not only the visible queue page. Completed tasks are excluded from overdue counts.
- Work queue: server-side title/reference search, status/priority/project filters, bounded 25-row pages and exact filtered counts.
- Projects: context and dates; open a project's filtered work. The project picker/cards show at most 100 recent projects (explicitly labelled).
- Task details: readable dates with full timestamp on hover, record attribution, checklist context, and editable status/priority/handover notes.
- New task: create a real record and see it in both portal and Desk.
- Share a task URL using `?task=TSK-...`. A fresh page requires login, then opens the referenced task.
- “See how it works”: the actual read/write/auth/shipping boundaries, without claiming every lifecycle feature is configured for every document.

## Architecture and trade-offs

| Operation | Path | Behaviour |
|---|---|---|
| Totals/search | `/api/task/portal/*` | App-owned read-only SQL projection; checks both document read permissions; uses framework tenant context and parameterized values; tenant-safe project join; metadata-derived/dialect-safe table names. |
| Create/update | `/api/document/Task` | Existing framework lifecycle API: permissions, hydration, validation, persistence and configured hooks. No raw SQL writes. |
| Login/logout | `/api/auth/*` | Uniform identity with extensible metadata; bearer token in memory only; server logout revokes session. |
| Permission hints | `/api/system/status` | Hide write/create actions for a read-only account. These hints do not replace backend checks. |
| Hosting | `/task-portal/` | Public compiled frontend assets. Business APIs remain protected. |

The footer shows **local observed HTTP durations**: parallel overview+queue fetch time and last document-save time. Different payloads and work are involved; these are not controlled benchmarks, p95 measurements or lifecycle-versus-SQL capacity conclusions. Use the existing isolated Locust matrix and its documented reports for those comparisons.

The example is an **internal tenant-wide operations portal**. It does not implement customer record ownership, a public upload surface, KYC authorization/retention policy, approvals, production TLS, or a microservice migration. Those require explicit domain controls. Task change-history generation depends on document metadata; this example does not advertise automatic Task version history. Project tracking remains its existing configuration.

## Develop, verify and ship through the CLI

```powershell
python baobab.py portal install task operations   # npm ci, own lockfile
python baobab.py portal dev task operations       # Angular + API proxy, port 4300
python baobab.py portal format task operations
python baobab.py portal test task operations      # isolated browser unit tests, no DB
python baobab.py portal sdk-test                  # single framework-owned package tests
python baobab.py engine stop                      # Windows: release a running server JAR
python baobab.py test run                         # build portals + H2 backend + CLI + portal tests
python baobab.py portal e2e task operations       # real browser workflow, fresh owned H2 server
python baobab.py portal build task operations     # production browser build + staging
python baobab.py app package task                 # source, manifest and staged assets; no node_modules
python baobab.py up --no-setup                     # use already verified/built artifacts
python baobab.py down
```

On Linux/CI install a headless Chromium browser and set `CHROME_BIN`; Windows checks Chrome then Edge if the variable is absent. Backend integration tests use in-memory H2, not `.baobab/local-db`. `portal dev` is a foreground process: stop it with Ctrl+C. Existing running services need restarting after a new manifest/backend build; `up --no-setup` deliberately does not rebuild.

`portal e2e` uses the already-built server JAR and the portal's locked Playwright dependency. It starts its own loopback server with a new in-memory database, verifies the test-run identity before adding synthetic fixtures, and stops that server in `finally`. Login, search, checklist-preserving updates, task creation, logout and mobile layout are exercised in an actual browser. Logs, screenshots and JSON results (including failed attempts) are retained in `.baobab/test-runs/<run-id>/`. It never targets the normal workspace database; the server must be rebuilt through `test run` after Java changes.

Angular 20 and Tailwind v4 have their own `package.json` and lockfile, independent of Desk. The portal imports `@baobab/portal-sdk`, a linked framework-owned package at repository-root `baobab-portal-sdk`, rather than maintaining an API client copy. Fix the SDK once and rebuild installed portals to ship the change; already-deployed bundles do not change automatically. Source is in `src/`; application UI is `src/app/`; the read model/controller are in the owning Task Java module. `src/main/resources/baobab/portals.json` registers the prefix and compiled assets are staged beside it under `portals/operations`.

Tailwind is compiled through `.postcssrc.json`, not loaded from a CDN. Responsive workspace/overview/project grids use utilities directly in the templates. Reusable panels/buttons use `@apply`; brand tokens are declared in `@theme` and app-specific styling is in the components layer so utilities remain overridable. Developers own this UI and can add libraries or their own domain components without altering the SDK or Desk.

Tests cover accurate tenant totals, bounded pages, literal wildcard search, permissions, login boundary, safe interpolation, lifecycle API writes, read-only behaviour, relative timestamps and repeatable CLI seeding. HTTP integration also verifies public assets versus protected APIs and denied read access. Functional browser verification and actual measured results are recorded in `docs/TASK-PORTAL-VERIFICATION.md` at repository root.
