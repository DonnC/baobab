# Baobab framework assessment and release gates

Assessment date: 2 October 2026; benchmark and seed verification updated 3 October 2026. Scope: repository implementation, automated tests, local setup and the Frappe v16 reference reviewed on the assessment date. This is an engineering review, not a penetration test or a production capacity certification. Findings below distinguish code evidence from recommendations and work completed in this change.

## What Baobab is

Baobab is a document-driven foundation for internal business applications. It aims to remove recurring infrastructure work while leaving domain rules in ordinary Java code. A document definition supplies the shared contract for form authoring, storage, generated Java models, lifecycle hooks, naming, relations and default HTTP operations. Angular supplies the desk, Spring Boot hosts the runtime, and Python supplies operator workflows.

It is not an ERP product, a Frappe port, or an attempt to reproduce the ERPNext catalogue. Its strongest direction is a useful business-application shell for teams already working with this stack. That is a defensible scope: fewer primitives, with better guarantees, matter more than a longer feature list.

My understanding is strongest around the document contract, core/server/app boundaries, generic request flow, tenancy, hooks, authoring, CLI and storage paths. Browser usability conclusions are based mainly on source and existing screens, not user studies. Production throughput, recovery objectives, hostile multi-tenant isolation and upgrade compatibility remain unproven until tested in representative environments. A single percentage of understanding or maturity would conceal those differences.

## How it achieves the goal

The useful chain is:

```text
Authored definition -> persisted UI schema + extracted backend metadata
                    -> generated Java and migrations
                    -> document services and storage
                    -> generic REST operations and Angular desk
```

The important distinction is between framework-owned generated bases and developer-owned public classes/services. The former should be reproducible; the latter should remain safe extension points. Physical fields support predictable queries while JSON payload fields allow controlled evolution. Virtual documents and persistence adapters provide an escape hatch instead of forcing every business object into the same table model.

For the stack to earn its place, Spring should own hosting, dependency injection, transactions, security and bounded executors; Angular should own component composition and reactive UI; Python should own installation and operations. Avoid rebuilding mature capabilities inside Baobab merely to resemble another framework.

## The good

- One metadata contract connects backend and UI rather than maintaining unrelated CRUD definitions.
- Explicit lifecycle stages and document listeners give business behavior a recognizable home.
- Core, host and app modules are meaningfully separated. Runtime-loaded apps do not need to become host dependencies.
- Naming, tenant context, relation hydration, permissions, files, audit/version documents and default APIs already have real implementation, not just README promises.
- Generic documents coexist with typed Java services. Generic callers intentionally retain a generic result after typed behavior executes.
- Adapters, custom services, whitelisted methods and client scripts support extensibility. They are useful precisely when their limits and trust requirements are explicit.
- The reference Task app supplies a concrete end-to-end example. Expand this into a tested compatibility contract rather than adding many demonstration apps.

## The bad and the ugly

The main weakness is not missing ERP features. It is the gap between a convincing happy-path demonstration and guarantees at failure, security and operational boundaries.

| Area | Evidence and consequence | Next release gate |
|---|---|---|
| Authentication | Custom identity API/providers and Spring user stores return a uniform identity with metadata. The desk uses API-backed login and guarded routes. Bounded rate limiting and optional JDBC sessions provide shared expiry/revocation across replicas. | Configure TLS, trusted proxies and secure administrator provisioning; choose MFA/reset/SSO policy. Verify authentication contention, failover and abuse behavior under sustained load. Browser tokens are memory-only; authenticated STOMP remains a separate gate. |
| Authorization | Document/module roles and machine identities exist, but file attachment access and realtime subscriptions need authorization against their associated tenant/document, not just an authenticated connection. | Negative tests for cross-user, cross-tenant, disabled-user, hidden-document, file and subscription access. |
| Third-party apps | CLI scaffolds, packages and installs source modules and persists install state. Manifest dependencies are not a compatibility resolver; packages can include build/test output; artifact identifiers require stronger validation. | Treat apps as trusted executable code. Add allowlisted packaging, safe identifiers, archive limits, version compatibility, dependency ordering, migration preflight and upgrade recovery. No sandbox claim. |
| REST | Generic CRUD aliases and whitelisted methods are useful. `BaobabDocumentController.parseFilters` currently returns no filters; list size has no explicit public upper bound. | Implement and validate the filter contract, field/operator allowlists, paging limits, stable errors and API contract tests. Never silently ignore a supplied filter. |
| UX | Metadata-driven desk/forms, list layouts, scripts and activity history reduce repeated UI work. Current page-local filtering/sorting can imply a result over the entire dataset. | Server-side filter/sort/pagination; tenant/user-aware cache reset; clear empty/loading/error states; keyboard and accessibility tests; task-based usability sessions. |
| Integrity | A version property is not a compare-and-set concurrency guarantee. General required-field/index contracts need consistent enforcement. Authoring spans files, generated output, schema changes and runtime registries without one atomic transaction. | Optimistic concurrency with explicit conflicts; metadata validation; database constraint/index tests; resumable authoring operations with staging and truthful failure responses. |
| Lifecycle | Cache publication and async dispatch originally occurred before commit. Audit null transitions used `Map.of`, which rejects null values; audit failures were swallowed. | Commit timing and nullable audit diffs are corrected here. Still require an immutable event snapshot and durable outbox for reliable delivery after crashes. |
| Backup and restore | Database SQL plus optional files is not complete disaster recovery. Runtime app state, schemas, app versions and secrets/configuration need a documented recovery inventory. | Restore to an empty disposable target, verify logical counts/checksums/relations, include app/version metadata, encrypt sensitive backups and measure recovery time. |
| Performance | Original datasource created unpooled connections. Role lookups, BCrypt verification and last-used writes can dominate every machine request. Cache is local and unbounded; job claiming needs a multi-worker concurrency guarantee. | Bounded pool added here. Measure auth/database costs, add appropriate bounded caches and revocation, indexes, atomic job claims, backpressure and metrics. Do not cache credentials indiscriminately. |
| Dependency maintenance | The parent pins Spring Boot 3.3.2. A newer JDK alone does not update the managed application libraries; no dependency vulnerability scan was completed here. | Select a maintained Spring line, audit dependencies and test framework/app compatibility before upgrading. Follow the official [Spring Boot support policy](https://github.com/spring-projects/spring-boot/wiki/Supported-Versions); this pass does not attempt a major stack migration. |
| Developer operations | Original setup pulled Git, refreshed a moving Vant tag, skipped tests and did not start/check both services. App installation alone did not compile the runtime-loaded module. | Managed one-command local setup added here. Require clean-machine Windows/Linux CI, lock discipline and explicit production deployment instructions. |
| Documentation | Main README explains the contract well, but some skill/reference paths point to documentation that is absent. Screenshots are not support/compatibility guarantees. | Maintain a current architecture map, contributor setup, supported version matrix, security policy, upgrade notes, API examples and operational recovery runbooks. |

Most severe remaining blockers are verified browser authentication, complete authorization coverage, authoring safety and recovery proof. Hiding a button does not protect an API. A tenant label does not itself prove tenant isolation. Successful backup creation does not prove restorability. Those distinctions should govern release claims.

## Frappe v16 comparison without feature parity

The official latest release endpoint resolved to [v16.36.1](https://github.com/frappe/frappe/releases/tag/v16.36.1) during this assessment. The user-provided [DeepWiki overview](https://deepwiki.com/frappe/frappe/1-frappe-framework-overview) is useful orientation, but official release notes and documentation are the source for current behavior.

Frappe's [v16 overview](https://frappe.io/framework/version-16) highlights workspace navigation, scrollable lists, sticky child-table columns, field masking, report print formats and Chrome PDF generation. These are useful design references, not obligations for Baobab. Frappe's [REST documentation](https://docs.frappe.io/framework/user/en/api/rest) also supplies a useful benchmark for an explicit document API and authentication contract.

| Inspiration | Baobab implementation | Assessment |
|---|---|---|
| Metadata-driven business documents | Vant definitions, extracted metadata, generated bases, typed extensions and generic document services | Strong conceptual alignment with a distinct Java-oriented implementation. Stabilize generation and schema evolution before widening scope. |
| Default document API | `/api/document` and `/api/resource`, machine clients, permissions and whitelisted methods | Useful foundation; incomplete filter semantics and bounded-query guarantees undermine an otherwise attractive default API. |
| Extensible apps and hooks | Python app operations, runtime app loading, ordered listeners/hooks and adapters | Good fit for trusted in-process modules. Do not describe class loading as sandboxing or installation as a complete upgrade manager. |
| Convenient desk | Angular navigation, authored forms, configurable lists and client scripts | Own-direction implementation. Evaluate navigability, wide-table behavior and task completion with users rather than copying visual appearance. |
| Sensitive-field presentation | Role/document permissions are present; no equivalent guarantee for field masking was established | Treat masking as an end-to-end server response policy, including exports, files, events and APIs, if adopted. |
| Reports and modern print/PDF | No matching mature general report/PDF subsystem was established | Legitimate out-of-scope area until demanded by real applications; integrate stack-appropriate providers rather than promise parity. |

There is no defensible performance comparison from code inspection. Frappe's advertised performance improvements are not a Baobab benchmark. Run Baobab's representative workload on its actual target database and publish reproducible results with hardware, dataset, authentication lane and configuration.

## Changes implemented in this pass

The main delivery is `python baobab.py`: a workspace-local CLI bootstrap followed by verified local preparation and managed service launch. `up`, `down` and `status` separate startup, process tracking, readiness and shutdown. Setup checks prerequisites, builds installed enabled apps and the host with tests, installs the committed client lockfile and verifies the desk build. It does not pull Git or refresh Vant implicitly. Ports are fixed to match the existing proxy; untracked port owners are not killed. Local H2 uses a separate path, and stopping retains data.

The server now has an explicit loopback-only local profile. Default settings disable trusted actor authentication, demo seeds, H2 console and core authoring. Unsupported/malformed/partial credentials fail instead of falling back. Demo-user upserts now hydrate existing fields before applying seed overrides: the previous replacement-document behavior could erase client secret hashes on restart. An authenticated websocket handshake is required outside the local lane, but subscription-level authorization is still a release blocker.

Hikari provides a configurable bounded connection pool. Cache publication/eviction and async hook submission are deferred until commit; write transactions bypass shared document snapshots. Audit versioning is synchronous within the document transaction, supports nullable diffs and propagates failures. PostgreSQL restore uses the configured username, stops on SQL errors and requests a single transaction. These changes improve guarantees but do not supply an outbox, optimistic locking or complete disaster recovery.

Regression tests cover local startup failures, health semantics, credential fallback, pooling, nullable audit changes and rollback behavior. Typed database reads now use the injected metadata registry instead of requiring a global Spring context. Stale Java test contracts and removed-app assumptions were repaired rather than disabling the suite. Authoring API tests isolate filesystem generation; dedicated writer tests use disposable workspaces. Test uploads and generated runtime schemas use `target` rather than normal workspace storage. A Windows/Linux CI workflow verifies preparation and CLI tests. CI configuration is not evidence that its remote runs have passed.

On this Windows host, Java NIO selectors failed with both the existing JDK and a current patched JDK. A standalone probe confirmed that a normal workspace-local Unix socket temporary directory resolves the failure. The CLI now supplies `jdk.net.unixdomain.tmpdir` to the server, Maven and forked tests on Windows; it does not change system-wide Java configuration or disable tests.

## Verification and next steps

### Verification completed on this host

- 187 Java tests passed across core, the reference app and server, with zero failures, errors or skips. Authentication tests cover custom providers without a local User mirror, Spring user stores, remote API mapping, tenant mismatch, expiry, revocation, nullable metadata and safe logging. Added checks cover protected admin/role lifecycle behavior and preserving example-user edits during bootstrap replay. The repeat-bootstrap authentication regression was demonstrated failing before its fix.
- 25 CLI regression tests passed, including isolated load-test configuration, failure cleanup, final-summary validation and automatic benchmark reports with honest missing-measurement handling. Previously verified locked npm installation and the Angular development build remain unchanged by this backend/CLI work.
- The root `up` workflow completed preparation and launched both services. Repeated `up` reused healthy processes; `down` stopped the tracked stack and retained data; `up --no-setup` restarted built artifacts.
- Live machine-client checks authenticated both seeded tenants, exercised Project create/update/read/delete through the desk proxy and API, denied an authenticated cross-tenant read and rejected malformed authentication despite an actor header. Project values and both tenants' credentials survived restart. Temporary test records were removed and both services were left stopped.
- The original load-test baseline is now replaced by isolated CLI-driven Locust scenarios. See [current coverage](../../tests/load/README.md). No production capacity, real PostgreSQL restore, penetration test, browser usability certification or remote CI run is claimed.
- Locust read, mixed and security scenarios passed at five users. A 20-user mixed run completed 1,122 requests and 118 CRUD cycles with zero failures/user exceptions. A final rebuilt two-user smoke completed 204 requests with zero failures. Test servers stopped afterward; hashes of normal H2 database files remained unchanged. These short H2 runs are correctness/concurrency checks, not a production capacity claim.
- The earlier benchmark-reporting smoke completed 303 requests, 32 CRUD cycles and 106 successful API writes at five observed users. The later [call-path suite and measured results](../../tests/load/RESULTS-2026-10-03.md) compare fifteen lifecycle, metadata, SQL, scalar-read and notification-dispatch paths at 500 users, ten-row SQL at 500/1,000 users, and a batch stress ladder at 2,000/5,000/10,000. The 5,000-user cell failed row reconciliation; 10,000 users had unfinished tasks forcibly stopped. Historical runs lacked individual completion coverage. These measurements expose contract/queueing investigation targets, not production capacity or universal speedups. New runs reject incomplete client coverage and explicit forced stops.

### Best next implementation order

1. Make one golden application work from a clean checkout, through API/desk CRUD, hooks, relations, restart and backup restoration. Keep Windows/Linux setup verification mandatory.
2. Finish authentication and authorization before any non-local deployment. Prefer a standard Spring Security identity integration and keep machine clients separate from human login. Add rate limits and sensitive-data redaction.
3. Make writes and authoring trustworthy: validation/constraints, optimistic concurrency, no destructive treatment of developer-owned code, staged authoring and an outbox for durable side effects.
4. Make third-party app upgrades recoverable, versioned and explicit. Apps remain trusted code; installation must not imply isolation.
5. Finish server query semantics and measure representative workloads with Locust, database metrics and correctness checks. Optimize only measured bottlenecks.
6. Prove recovery in a fresh target and document support, compatibility, releases and contribution expectations. Then decide whether wider desk/report features are justified.

Keep ordinary Java services/controllers and custom Angular features usable. Offer a convenient default path, clearly labelled advanced escape hatches and explicit guarantees that no longer apply when developers bypass the document lifecycle. That balance preserves flexibility without making the framework unpredictable.
