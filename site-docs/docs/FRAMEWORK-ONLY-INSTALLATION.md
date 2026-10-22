# Install Baobab

Install the compiled framework first, then add custom apps. Core starts without business apps and creates two initial accounts: the protected administrator and editable test user.

## Release files

Obtain the compiled Linux ZIP, SHA-256 sidecar and matching companion installer through a trusted release channel. Keep them together.

The examples use:

- `baobab-linux-wizard-20261020.zip`
- `baobab-linux-wizard-20261020.zip.sha256`
- `baobab-install-20261020.sh`

The companion verifies and extracts the ZIP. Task is a separate app package. A source archive is not a compiled release.

## Linux server installation

### Requirements

Java 17+, Python 3.10+ with venv/ensurepip, systemd and sudo must be available. The installer checks host prerequisites but does not install OS packages.

On Ubuntu:

```bash
sudo apt-get update
sudo apt-get install openjdk-17-jre-headless python3 python3-venv apache2-utils sudo curl iproute2
```

For PostgreSQL, provide an empty dedicated database and compatible `psql`, `pg_dump` and `pg_restore` tools. Install the appropriate PostgreSQL client package for your server.

### Transfer and install

Transfer the release files using your normal SSH account:

```bash
scp baobab-linux-wizard-20261020.zip baobab-linux-wizard-20261020.zip.sha256 baobab-install-20261020.sh operator@SERVER_IP:/home/operator/
ssh operator@SERVER_IP
```

Run from the received-files directory:

```bash
sudo bash baobab-install-20261020.sh ./baobab-linux-wizard-20261020.zip --check
sudo bash baobab-install-20261020.sh ./baobab-linux-wizard-20261020.zip
```

Select the database and enter initial passwords for `admin@baobab.local` and `developer@baobab.local`. There is no packaged default password.

The installer creates:

| Resource | Location |
| --- | --- |
| Non-login service account | `baobab` |
| Runtime | `/srv/baobab` |
| Compiled server | `/srv/baobab/runtime/server.jar` |
| Isolated CLI | `/opt/baobab-cli/venv` |
| Launcher | `/usr/local/bin/baobab` |
| Service | `baobab.service` |
| External properties | `/srv/baobab/.baobab/production.properties` |

The launcher enters the runtime as its service account. Your SSH account needs sudo permission. A root-owned service policy permits only start, stop and restart of `baobab.service`.

```bash
baobab status
baobab app list
```

Expect a healthy runtime and no custom apps.

### Open Desk

The backend listens on loopback port 8081 under `/baobab`. Configure [Nginx](NGINX-PREFIX-DEPLOYMENT.md) or an SSH tunnel, then open `/baobab/desk-ui/login`. Use workspace `default` and an installer-configured account.

The service starts automatically through systemd. Use HTTPS before sending credentials or sensitive records over an untrusted network.

## WSL local deployment

Use the same release files inside Ubuntu's Linux filesystem. Install Java 17+, Python 3.10+ with venv/ensurepip, `htpasswd`, `curl` and `ss`.

From PowerShell:

```powershell
wsl -d Ubuntu
```

Inside Ubuntu, run from the received-files directory:

```bash
bash baobab-install-20261020.sh ./baobab-linux-wizard-20261020.zip \
  --user --prefix "$HOME/baobab-wsl"
export PATH="$HOME/baobab-wsl-cli/bin:$PATH"
```

Choose H2 and set the two passwords. Open `http://localhost:8081/baobab/desk-ui/login` from Windows.

User-mode installation does not create systemd services or boot startup. Manage it explicitly:

```bash
baobab status
baobab stop
baobab start
baobab logs --lines 100
```

No PostgreSQL, Nginx, Maven or Node is needed for this packaged local deployment.

## Install a separate app on PostgreSQL

PostgreSQL app management requires CLI 0.1.7+. Check `baobab --version` and [update the CLI](#update-the-cli) if needed before installing an app.

Verify the app checksum and stage its package:

```bash
sha256sum --strict --check task-release-20261018.zip.sha256
sudo install -d -o baobab -g baobab -m 750 /srv/baobab/.baobab/releases/task-packages
sudo install -o baobab -g baobab -m 600 ./task-release-20261018.zip /srv/baobab/.baobab/releases/task-packages/
```

The CLI creates installed app directories under `baobab-apps/`. Keep package ZIPs under `.baobab/releases/`.

Pause Baobab traffic and external writers, isolate rehearsal integrations, and provision a separate empty rehearsal database. For local PostgreSQL:

```bash
sudo -u postgres createdb --owner=YOUR_DB_ROLE --template=template0 baobab_rehearsal_task
```

Use the actual database role in the install command:

```bash
baobab app install /srv/baobab/.baobab/releases/task-packages/task-release-20261018.zip \
  --writers-paused --side-effects-isolated \
  --rehearsal-db-url jdbc:postgresql://127.0.0.1:5432/baobab_rehearsal_task \
  --rehearsal-db-user YOUR_DB_ROLE
```

Enter the rehearsal password when prompted. The CLI captures a matched backup, rehearses against the separate database, compares existing data and constraints, then installs and verifies the live runtime.

The flags confirm precautions you have taken; they do not pause external systems automatically. Preserve the printed private snapshot directory in protected durable/off-host storage.

## Install a separate app on H2

From the user-mode runtime:

```bash
sha256sum --strict --check task-release-20261018.zip.sha256
baobab app install /absolute/path/task-release-20261018.zip
```

The CLI captures a matched snapshot and rehearses on a cloned H2 database.

## Check the installed app

```bash
baobab app list
baobab status
```

Open `/baobab/task-portal/` using the configured host and proxy port. Sign in with workspace `default` and the same credentials as Desk.

Create or edit a record and confirm it persists after refresh. Resume external writers after application checks pass. The managed installation restarts the runtime; no new Nginx app route is needed.

## Update the CLI

Verify the supplied wheel checksum. Retain the previous wheel and dependency versions, and stop other CLI operations.

```bash
sha256sum --strict --check baobab_cli-0.1.7-py3-none-any.whl.sha256
baobab stop
sudo /opt/baobab-cli/venv/bin/python -m pip install ./baobab_cli-0.1.7-py3-none-any.whl
sudo chmod -R a+rX /opt/baobab-cli
baobab --version
baobab start
baobab status
```

A CLI update changes tooling, not database schemas, app packages or the framework JAR. Use the compatible wheel supplied with your release.

## Update an existing installation

Use [guarded upgrades and recovery](DATA-SAFE-UPGRADES.md) for framework, app and portal replacements. Each supported transition requires a reviewed contract, matched backup and PostgreSQL rehearsal. Apply required intermediate transitions in order.

H2 supports rehearsed new-app installation, not existing-version upgrades. For app backup, deactivation and removal, see [custom app management](CUSTOM-APP-MANAGEMENT.md).

## Configuration

Edit external properties or app-supported configuration, then run `baobab restart`. Preserve configuration, secrets, database, uploads and app artifacts together for recovery. Do not edit compiled JAR contents.
