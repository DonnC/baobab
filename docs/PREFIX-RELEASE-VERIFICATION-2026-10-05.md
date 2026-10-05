# CLI 0.1.2 and prefix release verification — 2026-10-05

This release targets Python 3.10+ and Nginx/IP deployments mounted at `/baobab`.
It contains compiled Java/Angular builds, not a source-only installation.

## Checks completed

- Framework release built through `python baobab.py release server`: 83 core and
  124 server Java tests passed, with no failures/errors/skips. This includes the
  index transformation and private/public media prefix regressions.
- Task app and its Angular/Tailwind portal built through `release app task`;
  24 Task Java tests passed, with core tests rerun successfully.
- Nine Task portal browser unit tests passed through the CLI in Edge.
- Non-editable CLI wheel upgraded and checked: version 0.1.2, root `start` and
  `runtime configure` available. The same installed code exposed `start` on
  Python 3.10.11. Wheel metadata requires Python >=3.10.
- Directory-aware installed CLI startup reached readiness at
  `http://127.0.0.1:8083/baobab` against a disposable H2 memory database.
- Installed-wheel `status` reported readiness UP; `stop` and source-free
  `app install ... --no-restart` completed successfully.
- The first packaged prefix workflow exposed the loopback seeding helper's
  root-only URL check. A failing regression reproduced it; the helper now allows
  validated mount paths while retaining loopback/traversal restrictions. All 70
  Python 3.11 CLI tests were rerun successfully after that fix. The failed run
  cleaned up its owned server without touching the existing runtime.
- Final non-editable wheel rerun: all 70 tests passed on native Python 3.10.11,
  including the mounted seeding helper regression.
- Final installed-wheel `release verify --context-path /baobab` passed against
  compiled server/app JARs and production frontend builds. Run ID:
  `ba5e3876-1f75-4104-b12d-989e165742ab`. Checks covered login, server-side search,
  checklist relationships, lifecycle updates, attributed Task creation, logout,
  mobile layout, same-host Desk login/deep links and missing-asset 404s. Public
  and private media upload/content checks passed; anonymous private content
  returned 401. The manifest records `server_stopped: true`.

## Transfer fingerprints

| Payload | SHA-256 |
| --- | --- |
| `server-release.zip` | `9f42bce5a0ef85e743b05ca19c9b15bb4bf1058012c5678a8ef2e10a80c0356e` |
| `task-release.zip` | `d35c8698a307336c77e0070d9bb0e33d67c4b0a73611780d9a9ba4fd7615afe9` |
| CLI 0.1.2 wheel | `2e9d71b9b3bede25b22e7aa650be25a837afd21c250d46d49137dd4b9f30832d` |

- Python 3.11: 70 CLI unit tests passed.
- Native Python 3.10.11: the same 70 tests passed; `--version` reported 0.1.2
  and `runtime --help` exposed `configure`. This compatibility probe used the
  official Windows embeddable interpreter with the CLI's pure-Python dependency
  environment; it is not the recommended way to install Python on Linux.
- Angular Desk: production build completed; seven authentication browser tests
  passed in Edge, including mounted API requests and avoiding double prefixes.
- Shared portal SDK: five tests passed, including mount detection, explicit
  overrides, credential scoping, rejected sessions and multipart boundaries.
- Prefix configuration persistence was separately retested on Python 3.10.

## Scope and safety

The packaged browser workflow uses its own H2 in-memory database and owned run
directory. It creates synthetic records and media, not user/production data.
It checks public/private media links and denies anonymous private-file access.
The existing runtime at port 8081 was left untouched.

This is functional/release verification, **not a benchmark**. No new 1,000- or
10,000-user capacity result is asserted. Existing benchmark documentation remains
separate; backend tests and a browser pass cannot establish production capacity.

Linux systemd execution and the user's existing Nginx listener still require
validation on the target server. The guide provides the configuration and checks;
local Windows verification is not evidence that those target services ran.
