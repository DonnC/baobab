# Linux test-server deployment

> For current fresh releases use [framework-only installation](FRAMEWORK-ONLY-INSTALLATION.md) and [separate app management](CUSTOM-APP-MANAGEMENT.md). The version-specific examples below are historical; do not overwrite a booted runtime with them.

For a fresh installation use the [interactive one-command installer](INSTALLER-AND-UPDATES.md): extract the new compiled release and run `sudo bash deploy/install.sh`. It creates the Linux user and initializes chosen passwords for both initial accounts. The manual steps below remain useful for custom deployments; the wizard's configuration and service launcher supersede their external-auth-only assumptions. Do not run both installation paths on the same runtime.

The linked runbook now starts at **receiving/transferring the ZIP**, including
extraction, checksums and readable release staging. Use its separate framework,
app and portal update sections and major/sequential-upgrade rules for operational
changes; the manual examples here are not a complete migration plan.

For your existing Nginx and an IP/port URL mounted at `/baobab`, also follow the
[Nginx prefix guide](NGINX-PREFIX-DEPLOYMENT.md). It covers frontend/API routing,
private media, upload limits and updating the correct CLI executable.

This guide deploys compiled Baobab and the Task Operations custom Angular portal.
The release format is production-style; it is not certification of production
capacity or security. Linux execution must still be verified on your server.

## 1. Transfer the release files

The updated prefix-aware bundle is staged at `.baobab/packages/linux-prefix-20261005/`:

- `server-release.zip`: Spring Boot executable JAR and compiled Angular Desk.
- `task-release.zip`: Task app JAR, compiled Angular/Tailwind portal, runtime
  metadata/authoring/migrations and any additional dependency JARs.
- `cli/baobab_cli-0.1.2-py3-none-any.whl`: directory-aware operator CLI.
- `SHA256SUMS`: transfer integrity checks, not publisher signatures.

Copy this directory to `/srv/baobab-release` on Linux, preserving `cli/`.
The combined `baobab-linux-prefix-20261005.zip` contains this directory's contents;
extract it into `/srv/baobab-release`. The [updated verification record](./PREFIX-RELEASE-VERIFICATION-2026-10-05.md)
documents Python 3.10, build checks and mounted packaged browser tests.
The [CLI verification record](./CLI-RUNTIME-VERIFICATION.md) covers directory-aware
commands, installed-wheel checks and systemd testing boundaries.
No source checkout, Maven, Node or Angular development server is required there.
Keep the Java/Angular/Python source, lockfiles and migrations in your development
repository. Do not transfer the developer database or known demo credentials.

```bash
cd /srv/baobab-release
sha256sum --check SHA256SUMS
java -version
python3 --version
```

Use a currently patched Java 17 JDK, Python 3.10+ with venv/pip support, and a
dedicated PostgreSQL database for this test deployment. PostgreSQL must be reachable
from the host. The database user needs privileges for Baobab's startup DDL and app
migrations. Size the database/connection pool deliberately; no 10,000-user claim
follows from installing these packages.

## 2. Prepare a dedicated account and install the packages

### Create the Linux service account

This is the **Linux OS account** that owns files and runs Java, not a Baobab login
or database user. On a fresh Debian/Ubuntu host, check for an existing account first:

```bash
getent passwd baobab
getent group baobab
```

If neither exists, create a dedicated system user and its matching group:

```bash
sudo useradd --system --user-group --home-dir /var/lib/baobab \
  --create-home --shell /usr/sbin/nologin baobab
id baobab
```

This creates its home outside the runtime directory, with no login password and a
non-interactive shell. Do not run `passwd baobab` or grant it sudo access. Administrators
can still run commands as it using `sudo -u baobab`. See the
[useradd manual](https://manpages.debian.org/bookworm/passwd/useradd.8.en.html).
On other distributions check `command -v nologin` and use that shell path (often
`/sbin/nologin`). If the user or group already exists, inspect its ownership/purpose;
do not recreate it or silently repurpose an unrelated account.

### Prepare directories and install

Prepare an empty runtime directory, separate from the account's home, release and
CLI directories:

```bash
sudo install -d -o baobab -g baobab -m 0750 /srv/baobab /opt/baobab-cli
sudo -u baobab python3 -m venv /opt/baobab-cli/venv
sudo -u baobab /opt/baobab-cli/venv/bin/pip install \
  /srv/baobab-release/cli/baobab_cli-0.1.2-py3-none-any.whl
sudo -u baobab /opt/baobab-cli/venv/bin/baobab release setup \
  /srv/baobab-release/server-release.zip --target /srv/baobab
sudo -u baobab /opt/baobab-cli/venv/bin/baobab release install \
  /srv/baobab-release/task-release.zip --target /srv/baobab --no-restart
```

Pip needs access to its dependencies, or an administrator-provided compatible
offline wheelhouse. `--no-restart` intentionally leaves the runtime stopped while
you configure it. Run CLI operations as the same account that owns the runtime.

Expose the installed entry point once, without shell activation. First check
`command -v baobab`; if an unrelated executable already exists, do not overwrite it.
If the name is free:

```bash
sudo ln -s /opt/baobab-cli/venv/bin/baobab /usr/local/bin/baobab
sudo -u baobab /usr/local/bin/baobab --help
```

The wheel's entry point uses its venv interpreter, so activation is unnecessary.
An administrator can open an operator shell once with
`sudo -u baobab /bin/bash` (not an SSH/password login for the service account).
Then:

```bash
cd /srv/baobab
baobab runtime configure --port 8081
baobab start
baobab status
baobab logs --lines 50
baobab restart
baobab app list
baobab app install /srv/baobab-release/task-release.zip
baobab stop
```

Configure the database/authentication first, and supply secrets to that shell if
using CLI-owned startup. Commands discover the nearest runtime marker from the
current directory, including nested directories. `--target /srv/baobab` remains
available for scripts; an unknown directory fails rather than operating on a guessed
installation. Saved port/manager settings live in `.baobab/operator.json`, separate
from Spring configuration. A successful `baobab start --port 8082` also remembers
that port for later start/restart/status. Stop before changing defaults with
`runtime configure`.

These commands also recognize a source workspace. Development start prepares the
local backend/Desk; production start only runs verified compiled artifacts. Existing
`up/down`, `engine` and `release` commands remain available. `app install` selects
source installation in development and compiled installation in a runtime; it
never builds sources on production. `app create/package` and source backup/test
commands remain developer-workspace operations. `status` reports even a stopped
runtime; use `release status --target .` for strict deployment HTTP route checks.

The service account needs read/traverse access to `/srv/baobab-release` and its
packages. If root staged a private release directory, grant the `baobab` group
access to those specific files/directories before running the commands above;
do not make secrets or the runtime world-writable.

### Two application users are always seeded

On the first successful server startup against a fresh database, **both test and
production installations** create these application users in tenant `default`:

| Application identity | Purpose |
|---|---|
| `admin@baobab.local` | Protected framework superadmin with the System Manager role |
| `developer@baobab.local` | Editable example/test user, initially with the Developer role |

They are distinct from the Linux `baobab` account and your PostgreSQL database
principal. Installing ZIPs while the server is stopped does not seed database
rows; startup does. Restart ensures missing seed identities and preserves existing
example-user edits/credentials rather than resetting them. Supported document
operations cannot delete, rename, disable or demote the protected admin.

**`baobab.security.seed-demo-users=false` does not disable these two user records.**
Despite its historical name, the setting controls known demo machine credentials.
Production always seeds the two identities but does not assign the local demo
secret or a default human password. Local/test profiles can enable demo credentials
for onboarding; production login must use your configured authentication provider.
Creating the records is not the same as provisioning passwords in an external
identity system. Do not turn on demo credentials to make a network-facing test
server accessible. See [the seed policy](./AUTHENTICATION.md#seeded-system-and-example-users).

## 3. Configuration: defaults in JARs, overrides outside them

**Yes: operational settings can be changed in production and applied by restart,
without rebuilding the framework or app.** Do not edit embedded `application.yml`
or unpack/repack deployed JARs; that changes verified artifacts and will fail the
CLI checksum checks. Embedded configuration is a release default, not the operator's
editable configuration store.

The CLI explicitly loads `/srv/baobab/.baobab/production.properties`. Keep its
generated safety settings and add environment-specific settings, for example:

```properties
baobab.datasource.url=jdbc:postgresql://db.internal:5432/baobab_test
baobab.datasource.driver-class-name=org.postgresql.Driver
baobab.datasource.username=baobab_test
baobab.datasource.password=${BAOBAB_DB_PASSWORD}
baobab.security.authentication.api-url=https://identity.example.org/api/login
baobab.security.sessions.storage=jdbc
baobab.security.login-rate-limit.storage=jdbc
server.shutdown=graceful
spring.lifecycle.timeout-per-shutdown-phase=45s
spring.config.import=file:/srv/baobab/.baobab/config/task.yml
```

These datasource keys are **`baobab.datasource.*`**, not `spring.datasource.*`.
Replace the database and identity URLs with real endpoints. The identity API must
return the uniform Baobab user contract and trusted tenant/role assertions; see
[authentication](./AUTHENTICATION.md). There is no default production admin password
and no demo login fallback. An unconfigured provider deliberately denies login.

### YAML and custom-app settings

Create the imported file and its parent directory before starting. YAML is supported
through Spring Config Data; you can similarly import a framework-specific external
YAML file. The generated `production.properties` can remain the small entry point
listing those imports. A missing required import fails startup; use `optional:file:`
only for genuinely optional configuration.

Example `/srv/baobab/.baobab/config/task.yml`:

```yaml
# Illustration for a custom app that binds these settings;
# these are NOT existing Task Operations features.
apps:
  task:
    approval-required: true
    notification-endpoint: https://notifications.example.org
```

A custom app must read/bind these keys in its Java code, preferably through
`@ConfigurationProperties` with validation and an app-specific prefix. Arbitrary
YAML keys do not create behavior. App JAR `application.yml` files are **not**
automatically merged as independent app configuration: app classes are registered
after the host's initial configuration loading. Use explicit external imports;
adding/changing Java binding logic still requires a new compiled app release.

All apps share one Spring Environment. Namespace keys, avoid conflicting defaults,
and treat files as operator-managed configuration, outside app release directories.
They survive app upgrades. For settings that the app already supports, edit its
external YAML and restart the whole Baobab service, not a separate app process.
No automatic live configuration refresh is implemented. Angular build-time values
are different: changing those requires a frontend rebuild unless you deliberately
implement a backend-provided runtime-settings API. Never put secrets in browser config.

### Files or environment variables?

Use external files for readable non-secret configuration; use a secret manager or
restricted service environment for credentials. Both work. For the normal Spring
sources, higher precedence is: command-line arguments, JVM system properties,
environment variables, external config, packaged defaults. Imports override their
declaring file; later imports can override earlier ones. Avoid defining the same
setting everywhere. See [Spring's configuration reference](https://docs.spring.io/spring-boot/3.4/reference/features/external-config.html).

CLI `release start` deliberately forces loopback binding, its selected port, live
mode, core-authoring disabled, trusted actor auth disabled, demo credentials disabled
and H2 console disabled through command-line flags. File/environment overrides
cannot turn those safeguards off. Do not set a local/test/load-test profile on this
operational instance.

## 4. Start and check through the CLI

With `BAOBAB_DB_PASSWORD` securely supplied to the invoking environment:

```bash
sudo -u baobab --preserve-env=BAOBAB_DB_PASSWORD \
  /opt/baobab-cli/venv/bin/baobab release start --target /srv/baobab --port 8081
sudo -u baobab /opt/baobab-cli/venv/bin/baobab release status \
  --target /srv/baobab --port 8081
curl --fail http://127.0.0.1:8081/actuator/health/readiness
```

Your sudo policy must permit the selected variable; do not place the password in
shell history or a command argument. Status validates artifact hashes, readiness,
public portal/Desk routes and anonymous document-API rejection. It does not prove
that your identity provider or role permissions are configured correctly.

For a config edit, use `baobab stop`, edit the external config, then `baobab start`
with the same environment and port. CLI logs are in
`/srv/baobab/.baobab/logs/engine.out.log`. Restarting memory sessions logs users out;
JDBC sessions can persist across restarts. Browser tokens still stay in memory.

The server binds loopback. To inspect from your workstation without public exposure:

```bash
ssh -L 8081:127.0.0.1:8081 your-user@test-server
```

Open `http://127.0.0.1:8081/desk-ui/login` and
`http://127.0.0.1:8081/task-portal/`. Log in through the configured identity provider,
verify appropriate Task/Project permissions, create a disposable Task through the
portal, open it in Desk, and verify updates and access denial for an unauthorized
identity. For network access, use a TLS reverse proxy preserving the path prefixes
and `/api/` routes. Configure proxy trust intentionally; login IP throttling does not
automatically trust forwarded headers. Do not expose Actuator or the DB unnecessarily.

## 5. Optional systemd supervision

The CLI launches a background process; it is not a crash-restarting supervisor.
For supervised operation, first stop any CLI-managed runtime, then use a foreground
Java service. **Do not have systemd and the CLI both manage the running process.**

Example `/etc/systemd/system/baobab.service` (administrator-installed):

```ini
[Unit]
Description=Baobab test server
Wants=network-online.target
After=network-online.target

[Service]
Type=simple
User=baobab
Group=baobab
WorkingDirectory=/srv/baobab
EnvironmentFile=/etc/baobab/baobab.env
ExecStart=/usr/bin/java -Dbaobab.bootstrap.workspaceRoot=/srv/baobab -jar /srv/baobab/runtime/server.jar --spring.config.additional-location=file:/srv/baobab/.baobab/production.properties --server.address=127.0.0.1 --server.port=8081 --baobab.runtime.mode=live --baobab.runtime.allow-core-document-authoring=false --baobab.security.development-actor-auth-enabled=false --baobab.security.seed-demo-users=false --spring.h2.console.enabled=false
Restart=on-failure
RestartSec=5
TimeoutStopSec=60
UMask=0027
NoNewPrivileges=true
PrivateTmp=true

[Install]
WantedBy=multi-user.target
```

Adjust `/usr/bin/java` to your installed JDK. Create `/etc/baobab/baobab.env` with
`BAOBAB_DB_PASSWORD=...` and restrict it to root (0600); systemd reads it before
dropping privileges. Environment files are not shell scripts. Prefer an integrated
secret manager for stronger secret handling. Restrict external config files too.

```bash
sudo systemctl daemon-reload
sudo systemctl enable --now baobab
sudo systemctl status baobab
sudo journalctl -u baobab -n 100 --no-pager
```

To let the CLI control this unit, stop the CLI-owned runtime, install the unit and
run `systemctl daemon-reload`, then from `/srv/baobab`:

```bash
baobab runtime configure --manager systemd --service baobab.service --port 8081
baobab start
baobab restart
baobab status
baobab logs
baobab stop
```

The operator needs administrator-approved systemd/polkit permissions and journal
access. The CLI never silently invokes sudo or falls back to spawning Java after
systemd denies access. Without delegated permissions, an administrator still uses
`sudo systemctl start/stop/restart baobab`; configuration remains `manager=systemd`.
The CLI checks the unit's WorkingDirectory and server JAR against the runtime
before controlling it, and checks artifact hashes before starting/restarting it.
Its `app install` uses that same manager to stop/install/restart. Stop before
changing manager, service or saved port. The systemd unit determines the actual
listen port; keep its port and saved operator port in agreement.

Use `baobab restart` (or authorized `systemctl restart`) after external config
changes. Systemd launches Java directly, so its process has no CLI-owned PID record.
The unit does not itself perform the CLI's
startup artifact validation; `release status` verifies hashes as an operational check.
This is an example to validate on your distribution, not a Linux-tested service unit.

## 6. Updates, recovery and verification

**CLI 0.1.4:** use [the current guarded-upgrade runbook](DATA-SAFE-UPGRADES.md).
The replacement commands below describe the older CLI 0.1.3 procedure and are now
refused; do not bypass that refusal. Fresh installation elsewhere in this guide is
unchanged. H2 upgrades and transforming migrations are deliberately unsupported.

Before changes, back up the PostgreSQL DB, uploaded files, installed-app state and
external configuration, and test restoration. Stop the runtime using its actual
owner (systemd or CLI). With systemd stopped, install updates as the service account:

```bash
sudo systemctl stop baobab
sudo -u baobab /opt/baobab-cli/venv/bin/baobab release setup \
  /srv/next-release/server-release.zip --target /srv/baobab
sudo -u baobab /opt/baobab-cli/venv/bin/baobab release install \
  /srv/next-release/task-release.zip --target /srv/baobab --no-restart
sudo systemctl start baobab
sudo -u baobab /opt/baobab-cli/venv/bin/baobab release status \
  --target /srv/baobab --port 8081
```

Only include `release setup` if updating the framework. Retained artifacts are under
`.baobab/releases`; they are not DB backups. Migrations run during startup and can
change persistent data. Restoring an old app JAR is not database rollback. Never edit
executed migration files to recover. Inspect startup errors before repeated retries.

For isolated functional verification on the development/test host:

```bash
python baobab.py release verify --target /path/to/deployed-runtime
```

This needs the source-side browser runner and launches the deployed artifacts with
its own H2 test DB/files; it does not write to the operational DB. Locust remains a
separate isolated benchmark workflow: see [load-test documentation](../../tests/load/README.md).
Do not run stress tests against operational records. Windows build/verification is
not evidence of Linux/PostgreSQL performance; record your Linux smoke tests and
load-test provenance separately.
