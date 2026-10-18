# One-command install and updates

> Historical pre-20261015 release procedure. For new releases use [framework-only WSL/Linux installation](FRAMEWORK-ONLY-INSTALLATION.md) and [separate app management](CUSTOM-APP-MANAGEMENT.md). Do not follow older automatic Task installation or overwrite instructions below on a new or booted runtime.

For your own Ubuntu/WSL rehearsal with Java 17 and **H2 only**, start with [the dedicated local-testing guide](WSL-UBUNTU-H2-LOCAL-TESTING.md). It uses a home-directory runtime and the installer's `--user` mode; the server/systemd instructions below are a separate deployment path.

## Fresh Linux installation

### Recommended: one command from the received files

Receive these **three trusted release files** into the same directory:

- `baobab-linux-wizard-20261009-r3.zip`
- `baobab-linux-wizard-20261009-r3.zip.sha256`
- `baobab-install-20261009-r3.sh`

From that directory, for a fresh server installation:

```bash
sudo bash baobab-install-20261009-r3.sh ./baobab-linux-wizard-20261009-r3.zip
```

The companion script checks Python 3.10+, the outer ZIP digest, every inner payload
digest, inventory and safe extraction paths. It extracts to a private temporary
directory, invokes the installer, and cleans that temporary directory afterward.
No `unzip`, exported staging variables or manual extraction is required. Obtain
the script and digest through your trusted release channel: checksums alone do not
authenticate a publisher. Python must exist before a ZIP can be processed; if
missing, the script reports this and exits without installing it.

The installer reports `[OK]` / `[MISSING]` prerequisite status. It never runs apt,
installs Java or installs a PostgreSQL server. Missing prerequisites must be
installed by your OS administrator, then rerun this same command. It uses pip
only to create its private CLI environment and install the supplied wheel and
Python dependencies. Internet access is needed for those dependencies.

Optional preflight only: append `--check`. PostgreSQL endpoint/authentication
checks occur during install after entering that database's settings. Selecting
PostgreSQL requires `psql` (`postgresql-client`), even for a remote server. Java
needs 17+, Python needs 3.10+ with venv/ensurepip; root mode additionally needs a
running systemd host, sudo and polkit tools. Port 8081 and all target paths/account
must be available. Missing prerequisites do not create installation resources.

**Your failed original 20261009 install:** do not delete it or rerun a fresh install.
This narrowly scoped command recognizes the stopped old service with the wrong
JAR path, backs up and corrects its unit, and resumes setup using existing files,
credentials and DB configuration:

```bash
sudo bash baobab-install-20261009-r2.sh ./baobab-linux-wizard-20261009-r2.zip --resume-20261009
```

It refuses a running or unfamiliar service. If you already repaired/started it,
this recovery mode is unnecessary and deliberately refuses to modify it.

### Failure cleanup and its boundaries

For a **new attempt**, a caught failure or interruption triggers cleanup of only
the resources created by that process. It stops the new runtime, disables/removes
its new systemd registration, archives the runtime, CLI, launcher, rule and logs
to a private `baobab-install-failed.*` directory, and removes its newly created
service account/group. The printed recovery path contains sensitive config; do
not share it publicly. Runtime/H2 data is moved, not erased. If safe stop/archiving
fails, cleanup halts and explicitly reports retained resources.

Existing installations, Nginx, OS packages and PostgreSQL databases/users are never
deleted by cleanup. Once Java has started, migrations or seed writes may already
exist in PostgreSQL: use the dedicated database and normal backup/restore process.
Local cleanup is **not a database rollback**. SIGKILL, power loss, full disks and
external/concurrent modification cannot guarantee automatic rollback. Do not run
multiple installers concurrently. Recovery of an older existing failed install
preserves its resources rather than pretending they belong to this new attempt.

### Optional manual extraction

The steps below remain available for administrators who want to inspect/extract
the ZIP themselves. The recommended companion command performs these staging
checks automatically.

### 1. Receive the ZIP on the server

Start with the **complete transfer ZIP**, `baobab-linux-wizard-20261009-r2.zip`, from a trusted release publisher. This is not a Git source ZIP. It includes `server-release.zip`, `task-release.zip`, CLI 0.1.3, deployment scripts, documentation and `SHA256SUMS`. See [this release's verification notes](RELEASE-2026-10-09-R2.md).

If you received the ZIP on Windows, save it in Downloads (or change the local path below) and transfer it using an existing SSH account. No development checkout is needed. Replace `operator`, `SERVER_IP` and the remote home directory with your real SSH account/address; this account must have sudo rights for the root installer. It is **not** the `baobab` service account, which the installer creates later.

```powershell
$BaobabZip = Join-Path $env:USERPROFILE 'Downloads\baobab-linux-wizard-20261009-r2.zip'
Get-Item $BaobabZip
scp "$BaobabZip" operator@SERVER_IP:/home/operator/
ssh operator@SERVER_IP
```

If you received the ZIP another way, place it in your SSH user's home directory and continue in a Linux shell. Use the actual received filename for a newer release. Compare the outer ZIP's SHA-256 with a digest supplied through a trusted release channel, when provided:

```bash
sha256sum "$HOME/baobab-linux-wizard-20261009-r2.zip"
```

Checksums detect corruption, not publisher authenticity. Do not run a script from an untrusted ZIP simply because its included checksum file passes.

### 2. Extract and verify before running anything as root

On Debian/Ubuntu, install the extraction/checksum tools if missing:

```bash
sudo apt-get update
sudo apt-get install -y unzip coreutils
```

Extract into a new directory, not the running `/srv/baobab` directory. `BAOBAB_RELEASE_DIR` below is the directory containing the release you just received; keep this shell open or export/set its absolute path again when needed.

```bash
export BAOBAB_RELEASE_DIR="$(mktemp -d "$HOME/baobab-release-20261009.XXXXXX")"
unzip "$HOME/baobab-linux-wizard-20261009-r2.zip" -d "$BAOBAB_RELEASE_DIR"
cd "$BAOBAB_RELEASE_DIR"
ls -l server-release.zip task-release.zip cli/ deploy/install.sh SHA256SUMS
sha256sum --strict --check SHA256SUMS
```

Every checksum must say `OK`. Stop on any missing file or mismatch. Read `docs/INSTALLER-VERIFICATION-2026-10-05.md` (or the verification document accompanying your actual release) and its limitations before deployment. Keep the original ZIP and this verified directory for recovery.

### 3. Choose first installation or update

For a **new** installation, `/srv/baobab`, `/opt/baobab-cli`, `/usr/local/bin/baobab` and the `baobab` OS account must not already exist. The wizard deliberately refuses to adopt an unknown existing account/runtime. If a previous setup failed or those paths already exist, inspect them; do not delete them or recreate users just to bypass that check.

For an **existing** installation, do not run the fresh installer again. Use the framework, app or portal update sections below. Never unpack the outer ZIP over your installed runtime.

### 4. Run the fresh-install wizard

From the verified extracted release directory:

```bash
sudo bash deploy/install.sh
```

The wizard validates release checksums; checks Python 3.10+, Java and password-hashing tools; reports missing prerequisites without installing OS packages; creates the `baobab` system account (no interactive login); installs the CLI in its own virtual environment; installs the compiled framework and Task example app/Angular portal; configures `/baobab`; enables and starts `baobab.service`; and checks readiness, compiled frontend routes and anonymous API rejection. No Git checkout, Maven, Node or frontend build is needed on the server. Internet access is needed for Python dependencies.

The root install needs a running systemd host and sudo/polkit support. For a non-systemd container or a non-root evaluation, use the `--user` mode below. On failure, read the cleanup report and its private archive path before retrying; cleanup may stop if resources cannot safely be moved or the service cannot stop.

It asks for database choice and the two initial passwords. Default database is **persistent H2**, not a disposable test database. Choose PostgreSQL for your serious shared deployment; supply an existing dedicated database and credentials with migration permissions. It does not create or delete PostgreSQL databases/users. H2 onboarding is not PostgreSQL capacity certification.

For PostgreSQL, arrange the host, port, dedicated database, database user/password and network access with your DBA **before** choosing it in the wizard. The user must be able to apply Baobab migrations in that database; never point setup at an unrelated business database. For H2, the wizard stores data under `/srv/baobab/.baobab/data/`. An H2-to-PostgreSQL move later is a separate data migration, not a JDBC URL change.

The initial accounts are `admin@baobab.local` (protected System Manager) and `developer@baobab.local` (editable test/example user). Both identity records are always seeded on a fresh install. There is no default human password. The wizard prompts for separate passwords, hashes them using BCrypt and consumes its hash-only bootstrap file after initialization. Existing credentials are never reset on restart. Local login is optional outside wizard installations, and custom providers/API URLs/Spring authentication still take precedence.

For an isolated non-root smoke installation:

```bash
bash deploy/install.sh --user --prefix /absolute/new/path/baobab
```

This uses CLI-managed processes, not systemd; requires preinstalled dependencies; puts the command in `<prefix>-cli/bin` (add it to PATH). Both modes refuse existing runtime/CLI paths: this is **not** an unattended upgrade or a rerun/reset command. If setup fails midway, inspect the retained files and error before recovery; it does not delete your database to retry.

### 5. Verify the installed service and logins

After the wizard reports success, do not run stop/start merely to check it. Inspect the running installation:

```bash
cd /srv/baobab
baobab status
sudo journalctl -u baobab.service -n 100 --no-pager
baobab release status --target /srv/baobab
curl --fail http://127.0.0.1:8081/baobab/actuator/health/readiness
```

Readiness must be `UP`, compiled route checks must pass, and anonymous document access must remain denied. After configuring HTTPS/Nginx below, log in to Desk with each of the two chosen passwords. Check that admin has system access and the test user has only its assigned roles. Open `/baobab/task-portal/` and test a disposable Task. The installer includes the Task app/portal; it does not promise business demo records in an operational database.

For everyday control, use `baobab stop`, `baobab start` or `baobab restart` from `/srv/baobab`. They control the configured process owner; do not start a second unmanaged Java process beside systemd.

The command runs as the service account via sudo (your OS administrator authentication may be requested). A narrow polkit rule permits that account to start/stop/restart only `baobab.service`; it does not grant general root execution. CLI code is root-owned, while the runtime is service-owned. `baobab logs` works where journal permissions allow it; the explicit sudo journal command above avoids granting the service account access to all system logs. Installed apps are **trusted server code**, not sandboxed plugins: code running as the service account can access its database/files and control this service.

## External configuration and Nginx

Edit `/srv/baobab/.baobab/production.properties`, then `baobab restart`. Secrets are in `.baobab/config/secrets.json`, mode 0600, loaded as environment variables by the launcher. `spring.datasource.password=${BAOBAB_DB_PASSWORD}` references that file's JSON value; passwords are not command-line arguments or shell-evaluated scripts. Changing a secret requires restart. Keep these files out of source control and backup them securely.

The wizard binds Java to loopback port 8081. It generates `.baobab/config/nginx-baobab.locations.conf` but **does not overwrite or reload your existing Nginx**. Add this line inside your chosen existing `server {}` block:

```nginx
include /srv/baobab/.baobab/config/nginx-baobab.locations.conf;
```

Locate the actual server block serving your existing IP/port (on Debian/Ubuntu it is often in `/etc/nginx/sites-available/`, but do not assume `default` is the active site). Back up that site's file before editing it with `sudoedit`. Keep your existing listener and unrelated locations; add the include **inside** the selected `server {}` block, not at the top level. If `/baobab/` is already handled there, reconcile that conflict first rather than adding two competing locations.

Then validate and reload:

```bash
sudo nginx -t
# Run the next command only after the previous check succeeds.
sudo systemctl reload nginx
```

Your existing listener determines `<ip>:port/baobab/desk-ui/login` and `/baobab/task-portal/`; no new DNS name is required. Test those URLs, a portal deep link, an uploaded file and anonymous denial of a private file. Use HTTPS or a trusted TLS tunnel before transmitting real passwords across the network. Do not expose Java port 8081 separately to external clients.

The entire prefix is proxied without stripping it. Compiled frontend assets and portal deep links are served by Baobab; uploads remain behind the File API so private-file authorization is not bypassed by an Nginx filesystem alias. The example upload limit is 25 MB: align it with Baobab's multipart limits. Forwarded headers come from Nginx, never arbitrary client-supplied chains. See [the detailed prefix guide](NGINX-PREFIX-DEPLOYMENT.md) for proxy/TLS/cache considerations.

## Existing-installation updates: current guarded path

With CLI 0.1.4, ordinary `release setup` / `release install` cannot replace an existing
release. Use [the full guarded-upgrade runbook](DATA-SAFE-UPGRADES.md), which covers
framework-only, app-only, portal-only and coordinated changes, supported sequential
contracts, backup/restoration rehearsal, maintenance, application and recovery.
H2 upgrades and existing-value transformations are refused. App catalog version
changes currently count as transformations and are therefore also refused.

## Legacy update notes (CLI 0.1.3; do not execute on a current installation)

The following older procedures are retained as historical context, not operational
commands for CLI 0.1.4. They lacked enforced rehearsal/data-preservation gates and
are now blocked. Use the complete linked runbook above; do not bypass those guards.

| Change | Supported operation | Restart? | Database effect |
| --- | --- | --- | --- |
| Framework | Stop; `baobab release setup next/server-release.zip --target /srv/baobab`; start | Yes | Ordered startup migrations may run |
| Custom app, including portal | `baobab app install next/task-release.zip` inside runtime | Stop/install/start by configured manager | App migrations may run |
| Portal-only source changes | Build a new **complete app release** in development; install it normally | Yes today | No new migrations if none supplied |
| CLI | Stop administrative operations; update its virtual environment from the new wheel | Java need not restart for CLI-only update | None directly |

Frontend source is version-controlled in development, not compiled on the server. Do not manually patch installed assets: checksum validation will reject them. There is no separate portal-only update command, hot-swap guarantee or compatibility negotiator yet.

Framework/app installers retain previous compiled artifacts under `.baobab/releases`. That is **not** a database backup or automatic rollback. Startup replays ordered Liquibase migrations; changing an already executed migration is not a supported recovery procedure. Release metadata does not currently enforce a framework/app compatibility matrix.

### Update preparation: receive, identify, rehearse and back up

This preparation applies to **each** of the three update sections below, including a frontend-only change. For a complete transfer bundle, receive/extract/check it using steps 1–2 above into a separate new directory and set `BAOBAB_RELEASE_DIR` to that absolute path. Do not run its fresh installer. For a standalone compiled app ZIP, retain it intact for `release install` rather than expecting the outer bundle's installer or `SHA256SUMS`; obtain its published digest/release notes and use Update 2's file-staging commands. The CLI checks its internal inventory/checksums.

The installed `baobab` command runs as the service account, which may not be able to traverse your SSH user's private home directory or the mode-0700 extraction directory. **For a complete transfer bundle only**, stage the verified release files in a root-owned, readable location; skip this block for a standalone app ZIP and use Update 2's file staging instead. Do not relax permissions on your home, credentials or backups:

```bash
sudo install -d -m 0755 /srv/baobab-releases
export BAOBAB_STAGE="$(sudo mktemp -d /srv/baobab-releases/incoming.XXXXXX)"
sudo cp -a "${BAOBAB_RELEASE_DIR:?Set the verified extracted release directory}/." "${BAOBAB_STAGE:?Staging directory creation failed}/"
sudo chown -R root:root "${BAOBAB_STAGE:?Staging directory creation failed}"
sudo chmod -R a+rX "${BAOBAB_STAGE:?Staging directory creation failed}"
export BAOBAB_RELEASE_DIR="$BAOBAB_STAGE"
cd "$BAOBAB_RELEASE_DIR"
sha256sum --strict --check SHA256SUMS
```

These files contain compiled packages/docs, not operational secrets. For a standalone app ZIP, use the dedicated file-staging commands in Update 2 instead.

Record the current CLI, framework and app releases before changing them:

```bash
cd /srv/baobab
baobab --version
baobab status
baobab app list
sudo cat /srv/baobab/runtime/release.json
sudo cat /srv/baobab/baobab-apps/baobab-task/release.json
```

The last line is for Task: use the actual installed app directory for your app. Record the manifest versions **and artifact hashes**; current framework manifests may identify a snapshot JAR, so a filename/version alone is not a unique release identifier. Confirm the target package is compiled, app identity/artifact identity are unchanged for an update, and the release supports your source version, Java/Python/PostgreSQL versions, all installed apps and your external auth/API clients. If the new CLI is required, follow the CLI section before using the new package; do not upgrade it speculatively.

Rehearse the exact target package or required upgrade chain against a **restored copy** of your real database/files on the Linux test server. A fresh empty H2 boot cannot demonstrate an existing PostgreSQL migration is safe. Disable outbound jobs, email/notifications and production integrations on the rehearsal host; restored credentials and client IDs must not cause it to act as the operational server. Keep Locust/functional tests on isolated test data.

Once rehearsal passes, arrange maintenance and pause external REST writers, internal jobs, queues, uploads and any direct SQL writers. Stop the service using its configured manager:

```bash
cd /srv/baobab
baobab stop
baobab status
sudo systemctl is-active baobab.service
```

For wizard/systemd installations, `is-active` must report `inactive` (exit code 3 is normal for inactive). `failed` is not a healthy starting point: inspect the failure. For `--user` installations, omit systemctl and confirm the CLI-owned process stopped. Keep writers paused until post-update checks pass; stopping Baobab alone does not stop separate programs writing directly to the same database/storage.

Create a restricted snapshot **outside** the runtime. In your operator shell:

```bash
umask 077
mkdir -p "$HOME/baobab-snapshots"
export BAOBAB_SNAPSHOT="$(mktemp -d "$HOME/baobab-snapshots/pre-update.XXXXXX")"
sudo tar -C /srv -czf "$BAOBAB_SNAPSHOT/runtime.tgz" baobab
sudo tar -tzf "$BAOBAB_SNAPSHOT/runtime.tgz"
sudo sha256sum "$BAOBAB_SNAPSHOT/runtime.tgz" > "$BAOBAB_SNAPSHOT/runtime.sha256"
```

This captures the stopped runtime: installed compiled artifacts, app state, local uploads, external runtime configuration, private credential configuration and local H2 files **if they are under that runtime**. Include external file/object storage, database files outside the runtime, custom app configuration locations and off-process job state separately when applicable. Protect backups containing passwords/personal data; keep them encrypted off-host as well. Repeated full-runtime archives can include older `.baobab/releases/backups`; plan retention and disk space.

For PostgreSQL, the runtime archive does **not** include the actual database. With all writers still stopped, use matching PostgreSQL client tools (install them through your DBA/package manager if absent). This example assumes the wizard defaults for an existing PostgreSQL database; replace host, port, database and user with the real configured values:

```bash
pg_dump --host=127.0.0.1 --port=5432 --username=baobab --password \
  --dbname=baobab --format=custom --file="$BAOBAB_SNAPSHOT/database.dump"
pg_restore --list "$BAOBAB_SNAPSHOT/database.dump"
sha256sum "$BAOBAB_SNAPSHOT/database.dump" > "$BAOBAB_SNAPSHOT/database.sha256"
```

`--password` prompts; do not put the password in command arguments or shell history. A successful dump/list is not proof of restoration: restore into a separate test database and verify records, relations, credentials and migration history before the operational update. For H2, archive/copy only after **every** database-using process is stopped; never copy a live database file and assume it is recoverable.

Retain the old transfer ZIP/CLI wheel and record the configured service/launcher and Nginx site. If updating them, back up `/etc/systemd/system/baobab.service`, `/etc/polkit-1/rules.d/49-baobab.rules`, `/usr/local/bin/baobab`, `/opt/baobab-cli` and the actual Nginx configuration as well; these are outside the runtime archive. A virtual environment backup is for same-path/same-host recovery, not a portable Linux distribution.

**Current limitation:** `baobab backup create/restore` is source-workspace tooling, not yet a production-runtime backup/restore orchestrator. Do not assume it protects these upgrades. Automated pre-update snapshots, verified database recovery and transactional release rollback remain work to implement; the installer does not claim otherwise.

### Update 1: the main framework alone

Use this when you are replacing the framework server and its compiled Angular Desk, **not** changing custom app packages. Complete the preparation/backup section first and verify that the unchanged installed apps are supported by the new framework. A framework update does not automatically rebuild your custom app JARs or their portals.

With the runtime stopped and `BAOBAB_RELEASE_DIR` pointing to the verified incoming release:

```bash
cd /srv/baobab
baobab release setup "$BAOBAB_RELEASE_DIR/server-release.zip" --target /srv/baobab
baobab start
baobab status
sudo journalctl -u baobab.service -n 200 --no-pager
```

Wait for readiness `UP`, then:

```bash
baobab release status --target /srv/baobab
curl --fail http://127.0.0.1:8081/baobab/actuator/health/readiness
```

`release setup` replaces the framework JAR/Desk and retains previous server artifacts. It preserves external `production.properties` when already present, app installation state, custom app packages and uploaded files. Startup performs framework schema/bootstrap work and visits installed app changelogs; do not assume a framework-only package can never change the database or how existing metadata is interpreted. This is not an atomic, reversible migration of the entire system.

Check login, permissions, an existing document read/write, its hooks/audit/version behavior, **each installed app**, portal API compatibility, private files and representative external REST clients. Keep writers paused until these checks pass. If an app must be rebuilt for changed framework contracts/dependencies/SDK, this is a **coordinated framework+app release**, not a framework-alone update: stage all compatible packages while stopped, then start once.

For such a coordinated release, replace the framework with `release setup`, install each required app package with `release install ... --no-restart`, and only then `baobab start`. Preserve app identity and install order. Dependency JARs may be omitted from app packages when provided by the framework; verify the complete framework/app dependency set, not just Java source compatibility.

### Update 2: a custom app

On the **development/build machine**, commit the app's Java, metadata, authoring, append-only migrations, portal source and lockfiles. Update its manifest version, test against the intended framework, then build a new uniquely named compiled app ZIP using the CLI. Task example:

```powershell
python baobab.py release app task --output .baobab/packages/task-app-next-release.zip
```

This is an example output name, not a real published version. Normal release builds compile registered portals and Java and run backend tests. Run the app's own frontend/integration tests too; backend build success alone does not validate every custom screen. Do not use source `app package`, a raw source ZIP or `--no-build` as the routine production release path.

Transfer the new ZIP to the SSH user's home (for example with `scp` as in step 1), verify its publisher/digest and complete the common preparation/backup. For a standalone app ZIP, stage it so the service account can read it; use the actual received filename:

```bash
sha256sum "$HOME/task-app-next-release.zip"
# Compare the result with the trusted publisher's digest before proceeding.
sudo install -d -m 0755 /srv/baobab-releases
export BAOBAB_APP_STAGE="$(sudo mktemp -d /srv/baobab-releases/app.XXXXXX)"
sudo chmod 0755 "$BAOBAB_APP_STAGE"
sudo install -o root -g root -m 0644 "$HOME/task-app-next-release.zip" "$BAOBAB_APP_STAGE/app-release.zip"
export BAOBAB_APP_PACKAGE="$BAOBAB_APP_STAGE/app-release.zip"
sha256sum "$BAOBAB_APP_PACKAGE"
# Confirm this is the same digest as the received file.
cd /srv/baobab
baobab release install "$BAOBAB_APP_PACKAGE" --target /srv/baobab --no-restart
baobab start
baobab status
sudo journalctl -u baobab.service -n 200 --no-pager
# After readiness is UP:
baobab release status --target /srv/baobab
baobab app list
```

For packages inside the transfer bundle, set `BAOBAB_APP_PACKAGE="$BAOBAB_RELEASE_DIR/task-release.zip"` instead. Do not install that bundled example app unintentionally when updating an unrelated app.

The stopped-runtime workflow above gives you a checkpoint before migrations run. The short `baobab app install <compiled-zip>` also performs stop/install/start through the configured manager, but it does **not** add database backup, maintenance orchestration or post-migration acceptance checks. Use it only after those requirements are satisfied.

App installation swaps that app's compiled package and updates its installed state while retaining its order; Spring components, document metadata, migrations and portal routes are rediscovered on restart. Migrations can alter existing records/schema even though the framework JAR stays unchanged. Do not rename an app ID/artifact to "upgrade" it; that may install another module rather than update the existing one.

Verify existing records/relations, new fields, lifecycle hooks, audit/version history, permissions, background jobs, notification side effects, its portal and external clients. Migrations must carry old data into new shapes deliberately; metadata/schema generation is not a guarantee that a field rename/type change preserves business data. If compatibility requires a framework update, use the coordinated workflow above rather than starting the new app against an unsupported old framework.

### Update 3: a custom app portal

There is currently **no independent portal-only release/install command**. A portal-only source change is shipped as a **new complete compiled app release**. The server hosts that app's built frontend; production does not run `ng serve`, npm, React/Vue development servers or copy editable frontend source into a public directory.

On the development machine, change the portal, run its UI/API tests, retain version-controlled source/lockfiles, and build the containing app through `python baobab.py release app task --output ...` (substitute your app). Even with unchanged Java business logic, the package contains its JAR, migrations/metadata and rebuilt portals together. Update the app manifest version so the deployment is identifiable. Verify the package carries the same historical migrations and backend contracts unless an intentional backend change is part of the release.

Receive the app ZIP and perform the **same stopped, backed-up custom-app update procedure** in Update 2. Do not unzip frontend files over the installed portal or modify compiled JS in place: it breaks release checksums and bypasses the coherent app package. A full restart is required today; there is no portal hot-swap/zero-downtime claim.

A genuinely frontend-only release should introduce no new database migrations, but startup still checks the app's migration history and framework metadata. Inspect the package/release notes rather than assuming the filename proves it is frontend-only. Test the portal mount/deep links under `/baobab`, login/logout, guest/public routes if the app implements them, role denials, validation/submission, upload/private-file handling and browser console/network errors. Do not test real guest submissions against operational records during rehearsal.

Use hashed frontend assets, revalidate the served HTML entry point, and avoid blanket long-lived caching of HTML/auth/API responses. Test a browser that had the **old** portal open: older loaded JS can call newer APIs even after server restart. Document a refresh/relogin requirement where needed; an HTTP 200 from the portal is not proof of API compatibility. A frontend-only rollback still restores the **previous complete app package**, not just its CSS/JS files, and requires checking database compatibility before doing so.

### Major releases and required sequential upgrades

An upgrade path is a release contract, **not** something to infer from "major/minor" labels or the existence of Liquibase files. The current CLI validates package shape/checksums but does not enforce supported source versions, dependency ranges, ordered release hops or downgrade safety. It will not automatically fetch intermediate releases or stop an unsupported version leap.

Before proceeding, require the framework/app publisher's release notes to specify supported starting versions (ideally artifact hashes for snapshots), required intermediate releases, framework/app/portal/CLI dependencies, DB/runtime versions, preflight checks, migration/data-backfill steps, irreversible changes and rollback conditions. If that evidence is absent, treat the path as **unverified**, rehearse it and obtain a supported procedure rather than making an operational leap.

For example, if a publisher requires **A → B → C**, these labels are illustrative, not existing Baobab releases:

1. Obtain all three trusted release packages and the compatible app/CLI sets for each hop; verify hashes. Restore an A snapshot into an isolated rehearsal environment.
2. Upgrade A → B using the applicable framework/app procedures above. Start B, wait for readiness, inspect migration logs and complete any release-specific backfill/repair jobs. Validate real records and all installed app/portal/API contracts. Do not stage C immediately just because B's JAR installed.
3. Stop writers and B again; create and restore-test a **new matched B snapshot** with B artifacts/config/files and its now-migrated DB. Then perform B → C and repeat checks.
4. Repeat that proven sequence during the operational maintenance window. Keep traffic paused across hops unless the release procedure explicitly permits running users/jobs between them. Record completed hop, hashes, database history, migration outcome and acceptance results after each hop.

If B succeeds but C fails, the B snapshot is the nearest verified recovery point; restoring A artifacts onto a B/C database is not rollback. If a hop fails partly, do not mark it complete, advance to the next release or repeatedly start it without inspecting the database and release-specific recovery rules. A migration transaction may protect one change set; it does not promise that every schema change, data rewrite, file change and external side effect across startup is one reversible transaction.

Some releases can support A → C directly when C carries the complete compatible migration history, all prerequisite transforms and tested runtime/API contracts. **Require explicit evidence for that path.** Sequential SQL application within one startup is different from running required intermediate software releases: intermediate code may perform a data backfill or conversion missing from C. Likewise, app `install_order` controls startup order, not supported version hops.

For a breaking major update, plan a coordinated release of affected framework, apps, SDK-consuming portals and external clients. Prefer expand/backfill/contract transitions where feasible: add compatible structures first, migrate/verify data, switch consumers, then remove old structures in a later release. If old/new contracts cannot coexist, use a maintenance window or separately validated environment cutover; current Baobab tooling does not provide rolling-upgrade compatibility guarantees.

Never edit/remove executed historical migration files, casually reorder them, clear Liquibase history or manipulate checksums to force an upgrade. Create new migrations and follow an explicit repair procedure for a real mismatch. Back up migration history with the database; it is not sufficient to back up XML files alone.

### Recovery after an unsuccessful update

Keep all writers paused, stop the runtime and inspect logs. Do not restore a JAR while leaving a changed database merely because the application used to boot with that JAR. A code-only downgrade is permissible only when the publisher/rehearsal establishes backward-compatible DB and state; otherwise restore the **matched snapshot** from the last accepted hop.

The following is a same-host recovery outline for the wizard's `/srv/baobab` layout. Use the actual saved snapshot; verify its archive listing and digest, ensure enough disk space, stop every writer/process, and ensure the destination for the failed runtime does not already exist. The move preserves evidence rather than deleting it:

```bash
cd /srv
# Set these to the verified snapshot and a NEW evidence directory for this incident.
export BAOBAB_SNAPSHOT=/home/operator/baobab-snapshots/pre-update.ACTUAL_SUFFIX
export BAOBAB_FAILED=/srv/baobab-failed-INCIDENT_ID
# Only after confirming stop and snapshot validity:
if test -e "$BAOBAB_FAILED"; then
  printf 'Evidence directory already exists; choose a new path. Nothing moved.\n' >&2
else
  sudo mv /srv/baobab "$BAOBAB_FAILED" && \
    sudo tar -C /srv -xzf "$BAOBAB_SNAPSHOT/runtime.tgz"
fi
```

Replace the explicit placeholders; do not paste them literally. The guard refuses an existing evidence directory and restoration proceeds only if the move succeeds. Stop on any error; do not continue to startup. Confirm the archive restores `/srv/baobab`, its owner/permissions, previous artifacts, `.baobab/production-runtime.json`, app state, configuration and files. H2 under the runtime is restored with the archive; an external H2 path needs its separate stopped-file snapshot too. Restore external/object storage to the matching recovery point.

For PostgreSQL, **do not start yet**: the restored properties still reference the database that may have been migrated. Have the DBA create a fresh empty recovery database owned by the configured app user, then restore the matched dump to it. This avoids a blind destructive restore into the current database. Example, after the DBA creates `baobab_recovery`:

```bash
pg_restore --host=127.0.0.1 --port=5432 --username=baobab --password \
  --dbname=baobab_recovery --exit-on-error --no-owner --no-privileges \
  "$BAOBAB_SNAPSHOT/database.dump"
```

Use your real host/user/database. Review ownership/grants with the DBA; `--no-privileges` does not recreate custom database-level access policies. Edit the restored `.baobab/production.properties` to point to the recovery database and verify its credentials. Restore any changed service/CLI/Nginx files from their corresponding snapshot before starting; run `systemctl daemon-reload` only if the unit changed and `nginx -t` before any Nginx reload.

Start the restored runtime, wait for readiness and perform the same login, document, portal, private-file and integration acceptance checks before resuming writers. Restoring a snapshot loses later writes; reconcile any notifications/external actions already sent. Recovery is not complete until the restored application and its data agree. Do not automatically fail over traffic to an unverified restore.

### Moving servers or changing database engines

For a server move, install the **same verified release/compatible CLI** on the target, stop it, and apply the matched snapshot/recovery procedure above using a dedicated target database/storage. Reconfigure host-specific database URLs, file storage, secrets, service paths and Nginx; do not copy a Windows/Linux virtual environment as a portable installation. Keep the old server stopped/read-only during final transfer, verify the target, then switch the existing proxy route. Never let both instances accept writes to diverging databases without a designed replication/cutover plan.

H2 → PostgreSQL, storage-provider changes or destructive document-model changes need a separately rehearsed data migration. Changing `spring.datasource.url` creates/connects another database; it does **not** transfer users, business records, children/relations, names/sequences, audit/version history, auth credentials/sessions, Liquibase state or uploaded-file references. There is no general cross-engine migration CLI here today. Define and test an export/transform/import plan, integrity checks and recovery point before cutover; do not copy H2 migration tracking tables into PostgreSQL blindly or rerun production notifications/hooks during import without a deliberate policy.

### CLI updates

Record the old CLI version and keep its wheel plus dependency versions before updating. With no CLI operation running:

```bash
sudo /opt/baobab-cli/venv/bin/python -m pip freeze > "$BAOBAB_SNAPSHOT/cli-pip-freeze.txt"
sudo /opt/baobab-cli/venv/bin/python -m pip install "$BAOBAB_RELEASE_DIR/cli/baobab_cli-0.1.3-py3-none-any.whl"
sudo chmod -R a+rX /opt/baobab-cli
baobab --version
cd /srv/baobab && baobab status
```

These commands assume the verified readable release staging directory and restricted snapshot directory were set in preparation. Version 0.1.3 is the actual wheel bundled with this release; substitute the actual wheel filename when a later release changes it. This updates CLI code only; Java keeps running. Review release compatibility before operating an older runtime with a newer CLI. Pip installation is not an atomic CLI rollout: restoring the old wheel and pinned dependencies is the manual recovery path. A future versioned-venv/symlink update command would make CLI switching safer. The fresh-install Bash wizard intentionally refuses to overwrite an existing CLI.

### Local authentication boundaries

Private tenant-keyed credential rows are separate from editable User documents; login reads the current enabled status and framework roles. Renaming the example user's email does not automatically rename its login credential row. Current implementation covers the two bootstrap logins, not registration, password recovery, MFA or a complete credential administration UI. Do not invent password rotation by resupplying a bootstrap file—it intentionally does not overwrite rows. Use your custom auth provider for wider identity management until explicit local credential lifecycle commands are delivered. Existing sessions are bounded by their configured lifetime; role/disable changes are not an immediate global token revocation mechanism.
