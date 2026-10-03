# Contributing to Baobab

Baobab is an actively developed foundation for internal business applications, not a complete ERP or a Frappe port. Contributions should improve its document contract and operational reliability without adding unrelated ERP scope.

## Prepare and verify

Use a supported Python 3.11+, JDK 17+ (prefer a currently patched build) and supported Node LTS. From a checkout, run `python baobab.py` or `python3 baobab.py`. The launcher installs the local CLI, builds installed enabled apps and the server with tests, installs the committed desk lockfile and checks service readiness. Use `status` and `down` to inspect/stop; `setup local` prepares without starting.

Run CLI tests with the environment's interpreter: `baobab-cli/.venv/Scripts/python.exe -m unittest discover -s baobab-cli/tests -v` on Windows or `baobab-cli/.venv/bin/python -m unittest discover -s baobab-cli/tests -v` on Linux/macOS. Backend tests use isolated H2 databases; this does not substitute for PostgreSQL integration and recovery tests. The CI workflow covers Windows/Linux preparation and CLI regression tests. Browser behavior still needs dedicated automated coverage.

## Change ownership

- Put reusable document, metadata, persistence, naming and lifecycle contracts in `baobab-core`.
- Put HTTP/security hosting, workspace/bootstrap orchestration and concrete storage/runtime integration in `baobab-server`.
- Put domain-specific rules and listeners in the app module.
- Generated `_Document` classes belong to the framework; public document/service classes belong to application developers.
- Keep metadata and authored UI schemas together. Do not change executed migrations; add new migration files.
- Do not log real credentials, upload customer data, or commit runtime state/load-test results.

For behavior changes, add a failing regression test, implement the smallest reusable change and verify the affected path end to end. Security changes need negative tests, tenant isolation checks and explicit local/default configuration coverage. Setup changes need failure cleanup, repeated-run and occupied-port checks. Document intentional API changes and compatibility consequences.

Keep pull requests focused. Include the problem, scope, test commands/results, remaining limitations and screenshots only where they help review UI behavior. Read [the framework assessment](docs/FRAMEWORK-REVIEW.md) for unresolved release gates; do not describe a feature as production-safe solely because its happy-path test passes.

## Benchmark evidence

Always document benchmark runs, including failures and unreached concurrency targets. Use the isolated CLI runner: it writes per-run Markdown evidence and a comparison table automatically. Keep raw reports as local/CI artifacts, and publish sanitized measured summaries and reproducible commands in the load-test guide. Never turn a planned 500, 1,000–5,000 or 10,000-user level into a capacity claim without actual results.

Performance changes need comparable baseline/candidate builds, unchanged workload and security guarantees, per-operation latency/throughput, successful API write counts and correctness checks. Direct DB/notification paths must explicitly disclose omitted lifecycle, authorization, tenant, audit, transaction or delivery guarantees; enqueue timing is not completed-delivery timing. See [the benchmark protocol](tests/load/README.md#benchmark-levels-and-comparison-protocol). Missing instrumentation must remain clearly labelled, not guessed.
