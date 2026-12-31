# Contributing to Baobab

Documentation fixes, reproducible bug reports and small, tested changes are welcome.

## Get started

Follow the [quickstart](docs/start/quickstart.mdx), fork the repository and create a branch from `develop` for your change. Discuss large changes in an issue first.

## Make a change

- Keep reusable document, persistence and lifecycle contracts in `baobab-core`, hosting and HTTP integration in `baobab-server`, and business rules in custom apps.
- Do not edit generated Java base classes by hand. Keep developer-owned extensions separate.
- Add migrations instead of changing ones that have already run. Explain schema and API compatibility changes.
- Add regression tests for changed behavior. Include failure cases, permissions and tenant isolation where relevant.
- Never commit credentials, customer records, local databases, backups or runtime state.

## Verify

From the repository root:

```sh
./mvnw test                                   # Framework and CLI
(cd baobab-apps/baobab-task && ../../mvnw test)  # The Task example app, after ./mvnw install
(cd desk && npm ci && npx ng test --watch=false)
```

CI runs one Linux job on every pull request: the backend, CLI, Desk, SDK and documentation checks. It does not cover Windows or macOS, real PostgreSQL, the Python RPA SDK, bots end to end or Desk screens in a browser. Run those yourself when your change touches them. For the Python RPA SDK: `cd sdk/python/rpa && python -m pip install . && python -m unittest discover -s tests`. For PostgreSQL, point `BAOBAB_IMPORT_TEST_URL`, `BAOBAB_IMPORT_TEST_USERNAME` and `BAOBAB_IMPORT_TEST_PASSWORD` at a throwaway database; the CLI's backup and restore tests also need `psql` and `pg_dump`.

For documentation changes, run `npx --yes '@docs.page/cli@2.2.0' check --external-links off`. Comparisons with raw SQL must identify the lifecycle and security guarantees each path omits.

## Tester personas

Run one persona at a time, for example "use the baobab-newcomer agent". The eleven definitions in
[`.claude/agents/`](.claude/agents/) cover onboarding, app construction, integrations, automation, daily Desk use,
operations, adoption review, BRD delivery, workflow administration, security and PostgreSQL. They assess by default;
they do not fix the framework or launch other personas.

Each reads the [shared persona guide](.claude/persona-guide.md), chooses a small set of scenarios and records expected
and actual outcomes as pass, fail, blocked or not tested. Business journeys use ordinary-role sign-ins. Browser, API,
isolated-test and source-only evidence remain distinct; passing setup or a dry run is not proof of end-to-end delivery.

Run artifacts stay in `.baobab/persona-scratch/<run-id>/`; timestamped reports go under `.baobab/persona-reports/`,
with security reports in `.baobab/security/` and database reports in `.baobab/database/`. Findings retain evidence links
and distinguish duplicates from regressions. Existing services and data are preserved; cleanup affects only resources
created by that run. See each persona for its scope, budget and continuation rules. None of these private artifacts
belong in a commit or public issue without review; security details remain private.

## Submit a pull request

Open the pull request against `develop`. Explain the problem, what changed, how you tested it and any compatibility implications. Include screenshots for visible changes and add a short entry under `Unreleased` in [CHANGELOG.md](CHANGELOG.md). Follow the [code of conduct](CODE_OF_CONDUCT.md). Disclose vulnerabilities through [SECURITY.md](SECURITY.md), not a public issue.

## Branches

| Branch | Holds | Pull requests |
| --- | --- | --- |
| `develop` | The latest changes; the default branch | Features and fixes |
| `main` | Released versions only, each tagged `vX.Y.Z` | Releases from `develop`, and hotfixes |
| `release/X.Y` | Fixes for an older minor version, cut from its last tag when a newer minor ships | Backported fixes only |

Name your own branches `feat/…`, `fix/…`, `docs/…` or `chore/…`.

## Versions

The framework, Desk, the CLI and the SDKs share one [semantic version](https://semver.org), kept in the `VERSION` file at the repository root. Before 1.0, a minor bump (0.2.0) may change an API or a command; a patch bump (0.1.1) only fixes. From 1.0, breaking changes need a major bump.

```sh
python3 scripts/release/set_version.py 0.2.0   # write the version everywhere
python3 scripts/release/set_version.py --check # fail if any part disagrees
```

The CLI tests run the same check. Apps keep their own versions in `baobab-app.json`; new apps are scaffolded against the framework version of your checkout.

## Documentation and releases

`docs/` is the only documentation tree: the docs.page site. Add or update the page that matches your change rather than adding a separate guide, and record user-visible changes in `CHANGELOG.md`. When a change alters an API, a command or a limit, update the matching skill in `.agents/skills/` too.

To release: set the version on `develop`, move the changelog's `Unreleased` notes under the version and date, merge `develop` into `main`, tag `vX.Y.Z` on `main` and publish a GitHub release from the changelog. Versions below 1.0 and `-rc.N` versions are published as prereleases. A release names its exact commit and the verification it passed. Never move a tag or overwrite published assets, and never promise database rollback to an arbitrary version.
