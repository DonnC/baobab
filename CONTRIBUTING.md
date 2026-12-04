# Contributing to Baobab

Documentation fixes, reproducible bug reports and small, tested changes are welcome.

## Get started

Follow the [quickstart](docs/start/quickstart.mdx), fork the repository and create a branch for your change. Discuss large changes in an issue first.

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

```powershell
# Windows PowerShell
baobab-cli/.venv/Scripts/python.exe -m unittest discover -s baobab-cli/tests -t baobab-cli -v
```

```sh
# Linux or macOS
baobab-cli/.venv/bin/python -m unittest discover -s baobab-cli/tests -t baobab-cli -v
```

For documentation changes, run `npx --yes '@docs.page/cli@2.2.0' check --external-links off`. For load tests, use the [isolated CLI test runner](docs/reference/load-testing/README.md). Record the workload, environment, failures and actual results; planned concurrency is not demonstrated capacity. Comparisons with raw SQL must identify the lifecycle and security guarantees each path omits.

## Tester personas

`.claude/agents/` holds tester personas for Claude Code: a newcomer, an app builder, an integrator, an RPA engineer, an operator, a security reviewer, a Desk user, a critic and a project developer. Most try one part of Baobab as if for the first time; the project developer delivers a whole brief through the CLI and Desk. Each logs the gaps it finds to `.baobab/issues.md` as it works and writes a short report to `.baobab/persona-reports/`. Run one at a time, for example "use the baobab-newcomer agent", and turn its findings into issues or fixes.

## Submit a pull request

Explain the problem, what changed, how you tested it and any compatibility implications. Include screenshots for visible changes and add a short entry under `Unreleased` in [CHANGELOG.md](CHANGELOG.md). Follow the [code of conduct](CODE_OF_CONDUCT.md). Disclose vulnerabilities through [SECURITY.md](SECURITY.md), not a public issue.

## Documentation and releases

`docs/` is the only documentation tree: the docs.page site. Add or update the page that matches your change rather than adding a separate guide, and record user-visible changes in `CHANGELOG.md`. When a change alters an API, a command or a limit, update the matching skill in `.agents/skills/` too.

Maintainers record user-visible changes in the root changelog and keep dated test evidence separate. A release must identify an exact source commit, package checksums, installation instructions, compatibility limits and verification results. Framework, CLI and app versions are independent: do not infer one from another. Mark evaluation builds as prereleases. Never overwrite published assets or promise arbitrary-version database rollback.
