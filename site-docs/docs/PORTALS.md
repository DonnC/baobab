# Portals and custom business screens

Baobab supplies document services and an internal desk. It does not require every business interaction to look like a document form, and it is not a public web-form product.

An independently developed frontend can own its UI, routes, login experience and navigation. Compile it normally, mount it at a chosen host prefix (for example `/customer/`), and use Baobab's APIs. Angular is the CLI-assisted path; already-built React/Vue/other SPAs can use the same hosting contract. This is not runtime compilation of Angular templates pasted into a Web Page.

## Three different responsibilities

| Experience | Current delivery | Trust boundary |
|---|---|---|
| Independent portal | Compiled browser bundle in an installed app, hosted outside the desk | App publisher supplies trusted executable code; backend authorizes each API request |
| Existing Web Page | Saved HTML/CSS/JavaScript and app-provided onboarding seeds | Same-origin, full-trust code; only System Manager or Web Page Publisher may save it, in addition to ordinary document permissions |
| Configured dashboards / embedded App Screens | Planned extension, not implemented by this change | Reusable configured blocks or build-time registered Angular components; do not confuse these with independently hosted portals |

Publishing frontend files does **not** publish documents or grant anonymous CRUD access. Private portals can serve a login shell publicly while every business endpoint remains authenticated. Genuinely anonymous functions need deliberately scoped server endpoints; do not enable generic document APIs for guests.

Same-origin code is not a sandbox. Use a separate origin for third-party/untrusted frontends. There is no automatic iframe isolation, remote module federation, SSO federation or production KYC-vault certification in this implementation.

## Develop locally, build, ship

From the workspace root, using an existing owning app (`task` below is the reference example):

```powershell
python baobab.py portal create task customer /customer
python baobab.py portal dev task customer --port 4300 --backend http://127.0.0.1:8080
```

`create` invokes an explicitly installed global Angular CLI, creates a normal standalone workspace under `baobab-apps/baobab-task/portals/customer`, configures a linked dependency on the framework-owned `@baobab/portal-sdk` package and Tailwind v4/PostCSS, installs frontend dependencies by default, and records the prefix. It does **not** copy an API client into the portal. Use `--no-install` when you want to install dependencies yourself. If a global CLI is absent, it uses npx with the exact installed desk CLI version (which may require network access). Subsequent build/dev commands prefer the portal's own installed CLI. Baobab does not silently upgrade the desk's Angular version.

The SDK source lives once in [baobab-portal-sdk](../../baobab-portal-sdk/README.md); portals import `@baobab/portal-sdk`. Transport changes are made centrally, then enabled installed portals are rebuilt through `test run` or setup. Already-compiled deployments do not hot-update: ship a newly built compatible release. A developer source archive contains its frontend source, dependency declaration and compiled assets, not another SDK source copy. A production release contains compiled artifacts and runtime contracts only.

The deployed portal is served by the **main Baobab Spring server** at `<baobab-host>/<suffix>/`, alongside the protected APIs. Stop Baobab and that origin stops serving the portal. No extra portal server is required. `portal dev` is optional hot-reload development tooling, not the production hosting model. Cached browser content is not an offline operating mode; data calls still need a running Baobab backend.

Open `http://127.0.0.1:4300/customer/`. Development runs in the foreground; Ctrl+C stops it. `/api/**` and `/files/**` proxy to the selected backend. Run the backend separately using the existing Baobab CLI. Use an isolated test backend/database for destructive test scenarios, not production accounts and data.

Scaffolding sets the generated HTML base href to the hosted prefix. When registering an existing frontend, configure its HTML/router base to the same prefix for development as well as production; serving files under a prefix alone does not configure Angular's router.

For an existing Angular project inside the owning app:

```powershell
python baobab.py portal register task customer /customer baobab-apps/baobab-task/portals/customer
```

When ready:

```powershell
python baobab.py release app task --output task-release.zip
# On the destination, using the installed production CLI:
baobab release install task-release.zip --target C:/BaobabRuntime
```

The release command builds registered Angular portals, sets their base href, disables source maps, stages browser files, and packages the owning Java app with runtime resources. Production installation consumes compiled packages only and manages restart; it never rebuilds source. `app package` is still available for developer source distribution. See [production releases](PRODUCTION-RELEASES.md). Installation remains trusted code deployment, not an untrusted marketplace upload operation.

Production `/customer/` and `/customer/requests/123` resolve to the portal entry point. Missing JS/CSS/image assets return 404 rather than HTML. Serve `/customer/**` through the reverse proxy to the Baobab backend (not the Angular desk development server on 4200). Mounts cannot overlap or use reserved roots such as `/api`, `/desk`, `/desk-ui`, `/files` or `/login`. The compiled framework Desk uses `/desk-ui/` on that same backend.

For other frontend tools, build with `<base href="/customer/">` and configure the tool's asset base/router basename consistently, then:

```powershell
python baobab.py portal stage task customer path/to/browser-build
```

`stage` is framework-neutral; `dev` and `build` are Angular-specific. No SSR hosting is supplied: only the browser output is served. App packaging excludes dependency folders, frontend caches, local proxy files and ordinary build folders, but includes staged portal assets and frontend source.

## Manifest and lifecycle

`src/main/resources/baobab/portals.json`:

```json
{
  "version": 1,
  "portals": [
    {"id": "customer", "prefix": "/customer", "source": "portals/customer", "metadata": {}}
  ]
}
```

`metadata` is an extensible publisher-owned map. Do not put credentials or private customer data in frontend configuration. The source path is a CLI concern; the server only reads staged resources. Only installed, enabled apps are registered. App enable/uninstall changes take effect on restart; bundles with missing entry points fail startup rather than exposing a half-installed portal.

The registry is a startup snapshot, not a database lookup on each asset request. Entry points/assets currently use revalidation (`Cache-Control: no-cache`); configure an edge/CDN to cache content-hashed assets separately. Existing hashed files are retained during staging for older in-flight clients; manage retention as part of deployment. Staging is not a zero-downtime release manager. Ship and activate a release consistently across nodes.

App-shipped Web Pages are now **insert-only onboarding defaults**. Startup preserves existing tenant edits instead of replacing them. This also means source changes do not automatically upgrade an existing tenant's page. An explicit managed-source/fork/upgrade workflow is still required. Do not silently restore the old overwrite behavior to solve upgrades.

Existing Web Page scripts can use `page.signal` to stop asynchronous work and `page.onCleanup(() => ...)` to unregister timers/listeners. This is cooperative cleanup, not containment of arbitrary JavaScript. The helper context no longer returns the bearer token; that does not turn same-origin code into a security boundary.

The Task example now escapes record text, distinguishes overdue tasks from future tasks, uses the browser's local business date, and labels its limited fetch as a sample rather than a system total. These changes apply to new seeds. Review and update an existing tenant's saved example explicitly; startup intentionally does not replace its script. A server aggregate endpoint remains the correct next step for authoritative business dashboards.

## Portal API usage

The generated frontend includes a small framework-independent fetch client:

```typescript
import { BaobabApi } from '@baobab/portal-sdk';
const api = new BaobabApi('your-tenant');
await api.login(email, password);
const summary = await api.request('/api/customer/summary'); // Implement this scoped endpoint in your app.
```

Login uses the existing pluggable backend authentication provider and extensible universal user identity. Bearer credentials stay in memory and are cleared on expiry/logout/401. The example endpoint above is not a framework-provided API. The portal must implement its own login screens, session-expiry handling and authorized workflows.

Never embed machine-client secrets in a frontend. Server-to-server clients use distinct scoped machine identities. A tenant header is routing context, not permission to switch customers or tenants. Generic document permissions alone do not establish customer ownership of a record: enforce customer/partner ownership in the server service before allowing portal access.

## Serious business use: portals and 100+ services

Do not turn Baobab into one shared database that every microservice edits directly. Adopt it where its document lifecycle and business shell are useful, while preserving existing service ownership and independently deployable boundaries.

| Workload | Prefer | Why |
|---|---|---|
| Customer self-service | Customer-scoped summary and command APIs | Avoid unrestricted lists and repeated browser round trips; check ownership on every operation |
| Document approvals | A transactional business command using lifecycle services | Validate the transition and record approver/reason, hooks and audit; do not approve by raw status update |
| Operational dashboards | Tenant/user-authorized aggregate queries | Count/filter in the server/database; never label the first 50 fetched rows as system totals |
| Bulk migrations/imports | Bounded asynchronous jobs with validation, idempotency and per-row outcomes | Prevent large uploads exhausting request threads; retries must not duplicate business operations |
| Third-party systems | Scoped per-client identities and stable versioned APIs | Keep attribution, revoke one client independently and prevent cross-tenant access |
| KYC/document vault | Restricted metadata services plus protected file storage | Authorization, retention, encryption/key management, access audit and restore evidence are separate requirements |

The business commands, asynchronous import jobs and vault controls in this table are architecture requirements for the adopting app—not features delivered automatically by portal hosting. Existing authentication, document services and file APIs are building blocks, not proof that regulated use is ready.

For reads, an explicit aggregate query can avoid document hydration and hook overhead. For writes, skipping the lifecycle also skips the corresponding rules, audit/versioning and events unless the developer deliberately restores them. Compare both **latency and guarantees**, not only requests per second. Portal hosting does not change this distinction.

Before consolidating critical services, prove PostgreSQL connection-pool limits, request queues/timeouts, per-client quotas, bounded jobs, idempotency, cross-node sessions, file authorization, audit retention and backup/restore recovery. Notifications should follow successful transactions through reliable delivery rather than letting slow downstream services hold a document save open. Do not claim distributed transaction guarantees or an outbox merely because a hook exists.

Roll out one bounded workflow first (for example an approval queue), preserve existing APIs during migration, and establish operational ownership before expanding. Not every microservice should become a Baobab document or move into the same runtime.

## Verification and performance evidence

### Task Operations example (2026-10-05)

The Task app now ships a complete independent Angular 20 portal at `/task-portal/`, with an overview, searchable/filterable work queue, project context, task creation and lifecycle-backed updates. Its own source and lockfile travel with the app alongside compiled assets. `python baobab.py up` builds registered installed portals before Java packaging; demo records are explicitly opt-in through `portal seed-demo task operations`.

Use `python baobab.py test run` for backend/CLI/portal regressions and `python baobab.py portal e2e task operations` for the real browser workflow on a separately owned disposable H2 server. See [the example guide](../../baobab-apps/baobab-task/portals/operations/README.md) and [verification record](TASK-PORTAL-VERIFICATION.md). The historical starter checks below describe the earlier infrastructure change, not this full example's current dependency version or test coverage.

This change has functional tests for prefix boundaries, static/deep-link resolution, protected API access, source preservation, bundle staging, and frontend identity handling. Backend integration tests use isolated H2 databases; generated hosting fixtures live under `target`, not installed-app state. Angular builds/browser tests and SDK tests complement those checks.

These are **not** 1,000-user or 10,000-user capacity results. No production concurrency claim follows from serving a portal successfully or passing H2 tests.

Verification performed on 2026-10-04: Angular desk development build passed; the headless Chromium-based browser test passed for anonymous resolver selection and page cleanup; 41 CLI tests passed; three Node tests passed for identity/credential handling and example-page correctness. Real Angular scaffolding was also exercised through the CLI service in an isolated `target/portal-cli-smoke` workspace with dependency installation disabled. The standalone starter's dependency installation/build was not exercised; portal staging and packaging have separate functional tests. Backend tests boot isolated H2 contexts and exercise static hosting with development actor authentication disabled. This record is functional verification, not a performance benchmark.

The focused backend set passed 10 tests: two core validation tests and eight server tests, including successful anonymous public-page resolution with minimal public metadata, private-page denial, portal root/deep-link/asset handling and protected API access. The generated smoke starter used the operator's installed global Angular 18 CLI; the desk remains Angular 20. Portals own their dependencies independently. Use a suitably maintained Angular CLI for a real new portal; Baobab does not upgrade the operator's global tooling automatically.

Use the existing `python baobab.py test load` and `test benchmark` tools for baseline document/lifecycle-vs-direct-access tests; they do not yet represent a customer portal's business commands, permissions or vault workload. Add those scenarios before making a migration decision.

Required PostgreSQL benchmark matrix:

| Dimension | Compare |
|---|---|
| Concurrency | 500, 1,000, 5,000 and 10,000 active users; specify ramp and think time |
| Traffic mix | Human portal sessions plus 100 distinct machine clients, with measured writes per client |
| Read paths | Document fetch/list versus authorized aggregate/projected SQL |
| Write paths | REST lifecycle, internal lifecycle command and deliberate direct-SQL alternatives |
| Bulk work | Interactive requests during bounded imports and background notification delivery |
| Documents | Small records, realistic approvals, history-heavy documents and authorized file transfers |

Record p50/p95/p99 latency, successful throughput, failures, pool waits, CPU/memory, database load and correctness (audit/version/hooks/ownership/events). Report actual business transactions, not just HTTP hits. Every run must identify build, hardware, database, dataset size, workload mix and concurrency. Document bottlenecks and which guarantees a faster path omits. Use owned disposable databases/storage and synthetic KYC files only.

Pending product work: configured-page blocks, desk-embedded component registration, draft/publish/rollback releases, atomic multi-node portal rollout, database-enforced route uniqueness, automatic app ownership of legacy Web Page records, and customer-specific performance scenarios. These are deliberately not presented as completed.
