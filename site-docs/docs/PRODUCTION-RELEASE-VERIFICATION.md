# Development-to-production release verification

Verified on **5 October 2026**, using the Baobab CLI for builds, deployment,
runtime control and browser testing. This is a functional release check, not
production-capacity certification or a load benchmark.

## Result in plain language

The app can be built on a development machine and installed as compiled artifacts
into a running, source-free Baobab runtime. The runtime loads the app's Java
components, prepares its document contracts and migrations, and serves its
custom Angular/Tailwind portal. The compiled Baobab Desk runs on the same host.
No app compilation or frontend development server is needed during deployment.

A Task created through the custom portal was subsequently opened in the compiled
Desk. Both frontends used the same framework records. Editing through the portal
preserved the existing checklist and went through the document lifecycle;
aggregate/search reads used the Task app's tenant-scoped SQL projections.

## Artifacts and runtime

| Artifact | Verified output |
|---|---|
| Framework server and compiled Desk | `.baobab/packages/server-with-desk-20261005.zip` — 49,829,867 bytes |
| Task app JAR, portal build and runtime resources | `.baobab/packages/task-with-desk-20261005.zip` — 1,571,241 bytes |
| Installable production operator CLI | `.baobab/packages/cli-final/baobab_cli-0.1.0-py3-none-any.whl` |
| Separate runtime root | `.runtime/` — no app Java/Angular sources, Maven project or Node dependencies |
| Portal | `http://127.0.0.1:8081/task-portal/` |
| Desk login | `http://127.0.0.1:8081/desk-ui/login` |

The CLI wheel was installed into `.runtime/operator`, and its installed `baobab`
executable performed production setup/start/install/stop/status. Production did
not use the editable developer CLI for those operations. Java resolved from the
runtime host's installed JDK. The developer CLI ran the browser harness separately.
The runtime is located inside this checkout for local verification convenience,
but its configured root, classpath and deployed resources are separate; this is
not a clean-VM or container-image certification.

App packages contain runtime JSON/XML contracts alongside compiled binaries and
assets, not developer source files. Angular SDK code is bundled into the frontend;
there is no separately running SDK or portal Node process. The source archive
command `app package` remains distinct and is rejected by production installation.

## Deployment sequence actually exercised

1. Run `test run` through the CLI to build and verify backend and portal code.
2. Build a server release, Task release and operator CLI wheel.
3. Initialize a separate runtime from the compiled server package.
4. Start the server with no installed Task app.
5. Install the compiled Task package into that running runtime; CLI stops and
   restarts its owned process. Startup discovers 15 Task Spring components and
   processes 21 app changelog files from the deployed resource layout.
6. Upgrade the framework to include compiled Desk, then upgrade the Task portal
   to use its same-host Desk link. Previous artifacts and operational data remain.
7. Run installed-CLI `release status`: readiness, Desk login and portal return
   HTTP 200; anonymous document access returns HTTP 401; artifact checksums match.
8. Run developer-CLI `release verify` against the deployed artifacts, with its
   own disposable database and browser fixtures.

## Regression and browser evidence

- 229 Java tests passed across core, Task and server.
- 56 CLI tests passed, covering compiled-only packaging, source ZIP rejection,
  checksum failure, traversal rejection, retained upgrade artifacts/data, and
  disposable verification paths under the selected runtime.
- Four shared portal-client/compatibility tests passed.
- Nine Angular Task portal tests passed in headless Edge.
- Angular production builds passed for Desk and the custom Task portal.
- Full deployed-build browser run **`f7f4c27b-a6d7-4829-a1e3-d824139a881b`** passed.

That browser run checked login, overview totals, server-side search, related
checklist preservation, status persistence, Task creation with relationship and
attribution, logout cleanup, mobile layout, same-host Desk deep-link login,
visibility of the portal-created Task in Desk, and missing Desk asset HTTP 404.
No browser JavaScript errors were reported. Desktop/mobile/Desk screenshots were
retained; the desktop Desk screenshot was visually inspected.

The browser test seeded three projects and 18 tasks in its disposable H2 memory
database, then created one Task. Production credentials and operational records
were not used. Its manifest records `compiled_only: true`, the runtime root,
server checksum, app release inventories, `status: passed`, and
`server_stopped: true`. The normal runtime on 8081 remains running separately.

Evidence directory:
`.runtime/.baobab/test-runs/f7f4c27b-a6d7-4829-a1e3-d824139a881b/`

The tested deployed server SHA-256 is
`65d8917a807ef12b51ee41fcfff106a4b5e25bb1f062969025a4c69ebbb6fde2`.
Git provenance records revision `2b3fba75599a20d63f05520d06f0057f5a715199`
**with a dirty working tree**, not a clean tagged release.

## Request-time observations, not a capacity comparison

| Action in the final single-session run | Observed browser request time |
|---|---|
| Overview: optimized, tenant-scoped aggregate read | 14–49 ms across six reads |
| Queue: optimized, tenant-scoped projected read | 14–84 ms across six reads |
| Update an existing Task through document REST lifecycle | 57 ms, one request |
| Create a Task through document REST lifecycle | 34 ms, one request |

In plain language: the packaged app's reads and document writes completed, and
both frontends saw the persisted result. These timings include browser/network
overhead, use different payloads and cover only one functional session. They do
not isolate hook/audit/persistence costs, compare equivalent raw-SQL writes, or
establish latency at 500, 1,000 or 10,000 users. Use the documented Locust call
matrix for those controlled comparisons; no new heavy-load result is claimed here.

## Failures retained and corrected

- Initial restricted Maven dependency access failed; the approved build reran
  with dependency access. A subsequent Windows JAR lock was resolved by verifying
  the local Baobab process and stopping it through the CLI, then rebuilding.
- Run `d5acee74-ef00-4b3a-93b5-cd13f9eb8bf1` was correctly rejected by the test
  safety guard because its run directory was outside the selected runtime.
  Verification now creates its disposable paths under that runtime, with a
  regression test protecting the boundary; the guard was not weakened.
- Run `adc402ba-7f92-426f-80e6-ff118f2e93ca` passed portal actions but its harness
  tried to find a desktop-only Desk link while still at mobile width. The harness
  now restores desktop width before checking that link. The final run above passed.

## What remains operator configuration, not a packaging promise

The deployed runtime disables demo credentials and development actor-header auth.
Configure a real Spring/custom/API authentication provider before normal login;
the isolated test's example password does not authenticate to production.
The runtime used local H2 for this deployment exercise. PostgreSQL, TLS/reverse
proxying, shared session storage, database backup/restore drills, compatible
dependency versions and multi-node rollout remain deployment-specific decisions.
Retained JARs do not roll back database migrations, and checksums do not authenticate
an app publisher. See [production release operations](PRODUCTION-RELEASES.md).
