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

Stop local services before rebuilding. From the repository root:

```sh
baobab down
baobab setup
```

This runs backend tests and prepares Desk. Run CLI regression tests with the workspace interpreter:

```sh
baobab-cli/.venv/bin/python -m unittest discover -s baobab-cli/tests -t baobab-cli -v   # Windows: baobab-cli\.venv\Scripts\python.exe
```

CI runs one Linux job on every pull request: the backend, CLI, Desk, SDK and documentation checks above. It does not cover Windows or macOS, bots end to end, real PostgreSQL, Desk screens in a browser or load. Run those yourself when your change touches them:

```sh
baobab test automation                               # bots end to end through the CLI
baobab test automation --database postgres --desk   # the same on PostgreSQL, with the Desk screens
baobab test load                                     # Locust load smoke; see the load-testing guide
```

For documentation changes, run `npx --yes '@docs.page/cli@2.2.0' check --external-links off`. For load tests, use the [isolated CLI test runner](docs/reference/load-testing/README.md). Record the workload, environment, failures and actual results; planned concurrency is not demonstrated capacity. Comparisons with raw SQL must identify the lifecycle and security guarantees each path omits.

## Tester personas

`.claude/agents/` holds tester personas for Claude Code: a newcomer, an app builder, an integrator, an RPA engineer, an operator, a security reviewer, a Desk user, a critic and a project developer. Most try one part of Baobab as if for the first time; the project developer delivers a whole brief through the CLI and Desk. Each logs the gaps it finds to `.baobab/issues.md` as it works and writes a short report to `.baobab/persona-reports/`. Run one at a time, for example "use the baobab-newcomer agent", and turn its findings into issues or fixes.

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
