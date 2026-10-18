# Changelog

User-visible changes are recorded here. Entries under `Unreleased` are not a published release. Dated build entries describe verified packages, not a promise of production readiness. Framework, CLI and custom-app versions are independent.

## Unreleased

### Changed

- Shortened the README to one local setup path, with prerequisites, login details and stop/restart commands.
- Added issue and pull-request templates, community conduct guidance and this changelog.

## Build 2026-10-18

Source: [`6eb3713`](https://github.com/DonnC/baobab/commit/6eb3713a77af40ede89ff023f0b8adfeda190b86). Includes CLI 0.1.5. Evaluation build; not a stable framework release.

### Added

- Separate compiled app installation after the framework is running, with backup, deactivation, archival removal, reactivation and restore to a new target.
- H2 candidate checks and guarded PostgreSQL installation rehearsals that compare existing records and database constraints before accepting an app.
- Core-only Linux and WSL installation instructions and a separately packaged Task example.

### Changed

- Fresh source and compiled installations start with no custom apps. Task must be explicitly installed.
- App builds use a temporary Maven reactor; the framework build no longer depends on Task.
- Local installed-app state is no longer version-controlled. Existing source users must preserve their registry before updating; see [app management](site-docs/docs/CUSTOM-APP-MANAGEMENT.md).

### Fixed

- Installer database settings now configure the Baobab datasource as well as Spring's datasource.
- Runtime launch works from outside the service directory.
- Naming counters may advance during migration checks but cannot reset or move backwards.

### Verification and upgrade limits

The [verification record](site-docs/docs/FRAMEWORK-ONLY-VERIFICATION-2026-10-18.md) records 15 lifecycle checks each on isolated H2 and PostgreSQL, CLI regression tests and WSL installer checks. No new capacity benchmark was performed for this build.

This is a fresh-install package, not an overwrite upgrade. PostgreSQL updates require the documented artifact-bound backup and rehearsal procedure. Existing-version H2 replacement and destructive or data-transforming upgrades remain blocked. Follow [updates and recovery](docs/operate/updates.mdx).

## Earlier development

Before this changelog, work was recorded in Git and dated engineering notes. Major milestones include [compiled release packaging](https://github.com/DonnC/baobab/commit/1af9fa2), [authentication and benchmark tooling](https://github.com/DonnC/baobab/commit/30b3bea), and [PostgreSQL upgrade guards](https://github.com/DonnC/baobab/commit/a373a58). These are development milestones, not retroactively numbered releases.
