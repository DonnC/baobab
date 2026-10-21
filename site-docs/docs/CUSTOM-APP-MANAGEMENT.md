# Custom apps after framework installation

Task is an optional custom app, not a core dependency, bundled installer payload or automatic local-setup action. The framework can run indefinitely without it. A source checkout may retain the reference code for developers; production packages do not contain that source or app.

## Commands in a compiled runtime

Run from the runtime directory. Installation uses a trusted compiled app ZIP, never a source ZIP:

```bash
baobab app list
baobab app install /absolute/path/task-release-20261018.zip
baobab stop
baobab app backup task
baobab app uninstall task
baobab start
```

The plain install command applies to managed local H2. PostgreSQL installs additionally need paused writers, isolated side effects and an empty rehearsal database; see [FRAMEWORK-ONLY-INSTALLATION.md](FRAMEWORK-ONLY-INSTALLATION.md). Validation/rehearsal failure leaves the source installation stopped and its existing data intact; inspect retained evidence before retrying. A live activation failure retains maintenance and its matched backup for recovery.

Use CLI 0.1.7 or newer for PostgreSQL app installation, including PostgreSQL client 14. The original 0.1.6 probe could return no JSON result after COMMIT. Keep downloaded ZIPs in `.baobab/releases/task-packages`, not `baobab-apps/packages`. Installed app artifacts still live in `baobab-apps/<artifact-id>` and are created by the CLI. Invalid runtime app directories are rejected before the updated CLI stops the service.

For a genuinely new PostgreSQL app, historical/vendor-specific SQL is rehearsed as trusted app code rather than assumed safe from syntax alone. The clone and live comparisons must preserve existing rows, columns, constraints and sequence progress. This does not relax the static migration allowlist or append-only history requirement for replacement of an existing framework/app release. Java code, database permissions and external integrations still require publisher review and operational isolation.

`app backup` captures the whole runtime/database/config/files, because app rows may depend on shared users, files and other documents. This is not an isolated app-row export. PostgreSQL needs `pg_dump` and no other DB clients; H2 must be stopped. Copy completed private snapshots off-host and test restore.

Uninstall deactivates registration and retains artifacts and tables. After restart, that app's code/resources/portal are not loaded. It is not data deletion. Archived removal is separate:

To re-enable the exact retained release: stop the runtime, run `baobab app enable task`, then start it. A changed or replacement JAR is not accepted by this operation.

```bash
baobab stop
baobab app delete task
```

Removal prompts, takes a required snapshot, archives app files and removes registration. It does not drop business tables. Declared dependent apps must be deactivated first. Do not use uninstall/reinstall to bypass replacement safeguards.

## Matched recovery

Restore a cold snapshot into a new runtime directory:

```bash
baobab app restore /path/to/snapshot-UUID --target /new/recovery/runtime
```

For PostgreSQL also pass `--recovery-db-url jdbc:postgresql://HOST:5432/baobab_recovery_NAME` and `--recovery-db-user USER`; the password is prompted. The recovery DB must be separate and empty. The original runtime/database is not overwritten. Recovery stays stopped with CLI ownership so you can choose a free port, inspect data and explicitly plan cutover. Guarded PostgreSQL installation/upgrade backups containing `upgrade.json` use `baobab release upgrade restore` with the full data-safety runbook instead.

Restoring a snapshot can discard newer business writes if you later cut over to it. A binary rollback cannot undo arbitrary database migrations.

## App and portal updates

Build a new compiled app release on a developer host; its portal assets ship with the owning app's versioned resources. Use the existing `release upgrade identity`, `prepare`, `rehearse`, `apply`, `accept` and `restore` workflow for replacement, with an exact tested source/target contract. Keep old executed migration files unchanged and add new migrations. Follow intermediate supported versions rather than assuming a major leap is supported.

Do not copy a new JAR or portal files over a running release. A portal-only change still needs a compatible, consistent app release. Updating the CLI wheel does not migrate the database; retain runtime configuration and launcher behaviour while installing a compatible wheel into its managed environment.

See [DATA-SAFE-UPGRADES.md](DATA-SAFE-UPGRADES.md) for required contracts and blocked destructive/data-transforming changes. H2 new-app installation is supported by a separate local rehearsal path; H2 framework/app version replacement remains refused.

## Source development and a separate repository

Obtain the app's source through your normal trusted Git process. No specific public Task repository is assumed here. From a stopped framework development checkout:

```bash
python baobab.py app install /path/to/independent-app-source --no-build
python baobab.py setup local
python baobab.py up --no-setup
```

Source installation copies an external folder into managed `baobab-apps/` and updates private installed-app state. Builds use a temporary Maven reactor descriptor for explicitly selected custom apps; the framework's committed POM remains app-independent. Ordinary setup builds explicitly installed apps and portals. Removing an app from an existing workspace is an explicit operator action.

The installation registry is local state, not a framework source file to commit. If upgrading an older source checkout that tracked `.baobab/installed-apps.json`, back up that file before pulling this change and retain/restore your own registry afterward: Git can remove a formerly tracked file during the transition. This workspace's registry was retained when it was untracked. The packaged production installation/update process is independent of Git and does not use this source-checkout transition.

The publisher creates the separate compiled artifact with:

```bash
python baobab.py release app task --output task-release-20261018.zip
```

This builds the app's JAR and frontend assets. `app package` is source distribution, not a production release or data backup. App code is trusted code running in the shared JVM; snapshots and rehearsal do not sandbox malicious code or external integrations.
