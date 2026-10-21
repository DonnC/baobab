# Linux-targeted release verification: 5 October 2026

These are compiled deployment artifacts built and verified on Windows for transfer
to a Linux test server. Linux boot, PostgreSQL connectivity, real identity-provider
login, proxy routing and systemd operation still need verification on that server.

## Release artifacts

Output: `.baobab/packages/linux-test-20261005/`.

| Artifact | Bytes | SHA-256 |
|---|---:|---|
| `server-release.zip` | 49,829,867 | `2535048d0beb382a7b0c8a38fd8bfc7fa4e9ee197a830f3cd7989e0e4c390a4a` |
| `task-release.zip` | 1,571,242 | `d8126e3a12f3b9756a1419a8bc5d0bbaf2abbc67dca27e6063103caacae705dc` |
| `cli/baobab_cli-0.1.0-py3-none-any.whl` | 85,524 | `a4936e873edfb56be8c7fded8aef7b2d98deea38d92cea5e273ff3799c107a29` |

Built through `python baobab.py release server`, `release app task` and `release cli`,
without skipping build tests. Both Desk and Task Operations production Angular builds
passed. Desk emitted existing CommonJS optimization warnings; they were not build
failures. Maven passed 83 core, 122 server and 24 Task tests: 229 distinct Java tests,
zero failures/errors/skips. Core tests also ran again as part of the app reactor.

Revision: `1af9fa206c11c326f04246cf3e2b8de8ca80a61d`, dirty working tree during
verification (deployment documentation edits). This is not a clean tagged release.
Framework JAR SHA-256:
`65d8917a807ef12b51ee41fcfff106a4b5e25bb1f062969025a4c69ebbb6fde2`.
Task JAR SHA-256:
`b85b2d9924a66a4fd054096b9bce1284d2c274094dece3e52fdcc041e94b6d87`.
Checksums establish integrity, not trusted publisher identity.

## External configuration and restart check

A fresh source-free runtime was installed through the CLI at
`.baobab/release-check/linux-test-20261005`, separate from the existing runtime.
It used a dedicated H2 memory database on loopback port 8082.

1. Added `spring.config.import=file:./.baobab/config/release-check.yml` to its
   editable `production.properties`.
2. Set `management.endpoint.health.show-details: always` in the imported YAML.
3. Started with `release start`; readiness returned `UP` plus H2 database details.
4. Changed the YAML to `show-details: never`, stopped and restarted through the CLI.
5. Readiness returned only `{"status":"UP"}`: the external configuration change
   applied without rebuilding or modifying the JAR.
6. Stopped the temporary runtime through `release stop`.

This setting was a local-only probe, not a recommendation to expose health details.
No operational records were seeded. The existing runtime on port 8081 was untouched.

## Packaged application browser verification

Installed the compiled Task release with `release install --no-restart`, then ran:

```bash
python baobab.py release verify --target .baobab/release-check/linux-test-20261005
```

Run ID: `2751910e-9022-4aa5-ad98-54622c6e310f`.
Started: `2026-10-05T11:07:12.694850+00:00`.
Result: **passed**, `compiled_only: true`, `server_stopped: true`.
Java: Temurin 17.0.20.1. Database: owned disposable H2 memory.
The test host was `http://127.0.0.1:65236`, not the operational runtime.

All five browser checks passed:

- Login and tenant-wide overview counts.
- Server-side search, related checklist and persisted lifecycle update.
- Task creation with Project relationship and lifecycle attribution.
- Logout clears record data; usable mobile login, overview and sign-out.
- Compiled same-host Desk deep-link login, portal-created Task visible, missing
  assets return 404.

Local evidence is retained at:
`.baobab/release-check/linux-test-20261005/.baobab/test-runs/2751910e-9022-4aa5-ad98-54622c6e310f/`.
The transfer bundle also includes the JSON results and browser assertion log under
`verification/`. No test credentials/configuration are installed into the operational
runtime by these release packages.

These are functional release checks, not 500/1,000/5,000/10,000-user load results or
full-lifecycle versus SQL performance comparisons. No capacity claim was measured
in this release run. Use the isolated Locust workflows and retain benchmark reports
separately; do not stress operational records.

Follow [Linux deployment instructions](./FRAMEWORK-ONLY-INSTALLATION.md) for the server
smoke test, configuration management, identity setup and recovery boundaries.
