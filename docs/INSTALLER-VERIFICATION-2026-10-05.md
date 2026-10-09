# Installer/local-auth release verification — 2026-10-05

Release: `.baobab/packages/baobab-linux-wizard-20261005.zip`: installer, CLI wheel 0.1.2/Python >=3.10, compiled framework server/Desk, compiled Task JAR/Angular portal and deployment documentation. Source stays in development, not installed by the wizard.

## Executed checks

- Test-first CLI `engine build` failed because the new credential store did not exist, before implementation.
- Full CLI `engine build` after implementation: **83 core + 128 server tests passed**, no failures. New tests cover atomic bootstrap validation, password preservation, file consumption, tenant isolation, disabled users, public identity shape and custom-provider precedence. Existing authentication, persistence, app/portal and security tests remain included.
- CLI `release server --no-build` and `release app task --no-build` packaged the verified server and existing compiled Task assets. CLI `release setup/install` deployed them into a fresh source-free verification runtime.
- CLI `runtime configure/start` booted those packages on loopback 8084 with `/baobab`, production profile, its own **H2 memory test database**, demo credentials off, local authentication on and JDBC sessions/rate limits. Operational databases/files were untouched.
- Actual HTTP logins for `admin@baobab.local` and `developer@baobab.local` passed. `/api/auth/me` returned the universal local identity; admin retained System Manager; User API listed both seeded accounts without private credential hashes. Wrong password and wrong tenant returned 401; bootstrap file was consumed.
- CLI `release status`: readiness, compiled Desk login and compiled Task portal returned 200; anonymous User API returned 401; release checksums passed. CLI `stop` stopped the temporary runtime.
- Ubuntu WSL: Bash syntax/help and broad/existing-directory refusal passed. Real `htpasswd` BCrypt generation was exercised with dependencies extracted under an isolated temporary directory; Java 17.0.20.1 was executable there.

## Not claimed

The privileged fresh install, polkit authorization, systemd boot/restart persistence and actual Nginx include/reload were **not executed end-to-end**: WSL required a sudo password unavailable to the runner. The dependency installation attempt failed before installation; existing Linux app/service configuration was unchanged. Smoke-test the wizard on your Linux test server before treating it as a deployment baseline.

No PostgreSQL migration/restore, rolling-upgrade, production-throughput or 1,000–10,000-user capacity certification was performed. This is functional verification, not a Locust benchmark. Local password administration/recovery/MFA and automated production DB backup/rollback remain limitations in [installation and updates](INSTALLER-AND-UPDATES.md).
