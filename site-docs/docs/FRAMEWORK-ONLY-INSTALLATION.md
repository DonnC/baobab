# Fresh framework installation on WSL and Linux

Baobab starts with **no custom apps**. It seeds the protected admin and editable test account. Task and its portal are separate app releases installed only after core setup succeeds.

## Receive the files

Receive these matching framework files through a trusted channel:

- `baobab-linux-wizard-20261020.zip`
- `baobab-linux-wizard-20261020.zip.sha256`
- `baobab-install-20261020.sh`

Optionally receive `task-release-20261018.zip` and its separate `.sha256` sidecar from the app publisher. It is not inside the framework ZIP. A source repository ZIP is not a compiled release.

Keep matching filenames together. The companion script uses Python to validate and extract the ZIP; manual unzip/staging commands are unnecessary. The script and digest must themselves come from a trusted source. Checksums alone do not authenticate a publisher.

## WSL local deployment

Open your Ubuntu distribution from PowerShell:

```powershell
wsl --list --verbose
wsl -d Ubuntu
```

Everything below in this section runs inside Ubuntu as your normal user. Place the release files in `~/baobab-downloads`, copying from `/mnt/c/Users/YOUR_WINDOWS_USER/Downloads` if needed. Keep the installed runtime in Ubuntu's Linux filesystem.

The installer checks Linux Java 17+, Python 3.10+ with venv/ensurepip, `htpasswd` and other required host tools. It reports missing tools and exits; it does not install OS packages. On Ubuntu an administrator can review and run:

```bash
sudo apt-get update
sudo apt-get install openjdk-17-jre-headless python3 python3-venv apache2-utils curl iproute2
```

Choose new runtime paths if an earlier installation exists. Do not overwrite or delete your old WSL database. Stop the old runtime through its own CLI if it occupies 8081. A browser tab does not stop Java.

From the directory containing the three release files:

```bash
cd "$HOME/baobab-downloads"
bash baobab-install-20261020.sh ./baobab-linux-wizard-20261020.zip \
  --user --prefix "$HOME/baobab-clean"
```

Choose H2 and set separate passwords for `admin@baobab.local` and `developer@baobab.local`. There is no packaged default password. The CLI is installed in `~/baobab-clean-cli/bin`:

```bash
export PATH="$HOME/baobab-clean-cli/bin:$PATH"
cd "$HOME/baobab-clean"
baobab status
baobab app list
```

Expect readiness `UP` and an empty app list. Open `http://localhost:8081/baobab/desk-ui/login` from Windows. Use workspace `default` and your chosen account/password. `/baobab/task-portal/` should not exist yet.

No PostgreSQL, Nginx, Maven, Node or systemd service is required for this packaged local test. User mode is explicitly started/stopped, not configured to auto-start after WSL shutdown:

```bash
baobab stop
baobab start
baobab logs --lines 100
```

For an already installed runtime, use start—not the installer. Retain the launcher's IPv4 localhost compatibility setting when changing CLI wrappers. If Ubuntu readiness works but Windows cannot connect, inspect port ownership and WSL localhost forwarding rather than erasing H2 data.

## Install Task after WSL core setup

From the downloads directory verify the separate app digest, then install using its absolute path:

```bash
cd "$HOME/baobab-downloads"
sha256sum --strict --check task-release-20261018.zip.sha256
cd "$HOME/baobab-clean"
baobab app install "$HOME/baobab-downloads/task-release-20261018.zip"
baobab app list
```

The CLI stops the runtime, creates a matched private snapshot, rehearses the new app against a cloned H2 database, checks existing data preservation, and installs/restarts only after successful rehearsal. Now open `http://localhost:8081/baobab/task-portal/` with the same configured account as Desk. This is the normal custom-app path, not special Task installation logic.

## Linux server installation

Transfer the three framework files using your existing SSH account, not the future Baobab service user. For example, from PowerShell in Downloads:

```powershell
scp baobab-linux-wizard-20261020.zip baobab-linux-wizard-20261020.zip.sha256 baobab-install-20261020.sh operator@SERVER_IP:/home/operator/
ssh operator@SERVER_IP
```

Inside Linux, start in that received-files directory. Java 17+, Python 3.10+ with venv/ensurepip, systemd, sudo (including `visudo`) and other reported tools must exist. PostgreSQL needs an **empty dedicated** database and `psql`/`pg_dump`/`pg_restore` client tools. The wizard never installs PostgreSQL or Java for you. On Ubuntu, review and install missing prerequisites yourself:

```bash
sudo apt-get update
sudo apt-get install openjdk-17-jre-headless python3 python3-venv apache2-utils sudo
# Only if selecting PostgreSQL; use client tools compatible with your server:
sudo apt-get install postgresql-client
```

```bash
cd /home/operator
sudo bash baobab-install-20261020.sh ./baobab-linux-wizard-20261020.zip --check
sudo bash baobab-install-20261020.sh ./baobab-linux-wizard-20261020.zip
```

The wizard creates the `baobab` system user/group with a non-login shell and runtime home `/srv/baobab`. Do not manually create the account first. It installs the CLI under `/opt/baobab-cli` and exposes `baobab` through `/usr/local/bin`. It configures a service running the correct `/srv/baobab/runtime/server.jar`, not the old extra `server/` path.

The root-owned `/etc/sudoers.d/baobab-service-control` permits the service account to run only the exact start, stop and restart commands for `baobab.service`. The wizard validates sudo configuration and checks all three permissions without prompting before starting. It creates no Polkit rule; Ubuntu 22.04's legacy Polkit backend is not a dependency. An administrator may be asked for sudo authentication when invoking the outer `baobab` launcher, but the inner service operation never prompts for another identity.

Select PostgreSQL and enter the dedicated database settings, then choose the two initial account passwords. Keep passwords private. The launcher loads managed secrets without putting the DB password on Java's command line. The application runs under `/baobab` on loopback 8081. Initial core setup has zero custom apps:

```bash
baobab status
baobab app list
sudo journalctl -u baobab.service -n 100 --no-pager
```

Use SSH port forwarding for initial browser access or configure Nginx/TLS before exposing login. Loopback `127.0.0.1` from your laptop is not the remote server.

The installed launcher enters its own runtime before executing the CLI. You can run these commands from your normal shell without changing into the private `/srv/baobab` directory. On the server it uses `sudo -u baobab`; your operator account needs the corresponding sudo permission. The service account remains non-login.

### Previous failed server installation

#### Failed 20261018 service authorization

For the Ubuntu 22.04 failure that printed `Installation failed; cleaning only resources created by this attempt`, preserve the reported private recovery directory (on your server, `/var/tmp/baobab-install-failed.h8rqju`). It contains configuration and possibly credentials. Do not delete it or copy archived executable files back into the installation.

Run the new release's `--check` command above. If it passes, run the new fresh installer, choose the same dedicated PostgreSQL database and set the initial passwords again. The installer checks database authentication and requires an empty database before creating local resources. The old failure occurred before Java startup, but the empty-database check—not that assumption—determines whether fresh installation can proceed.

If preflight reports existing resources, inspect them with `sudo systemctl status baobab.service` and `sudo ls -ld /srv/baobab /opt/baobab-cli /usr/local/bin/baobab /etc/sudoers.d/baobab-service-control /etc/polkit-1/rules.d/49-baobab.rules`. Do not delete unfamiliar files to force a retry. If the database contains records, use matched recovery rather than fresh installation. No database, role or Nginx configuration is removed by this procedure.

#### Original 20261009 JAR path failure

Do not rerun a fresh installer blindly over `/srv/baobab` or manually delete its files. If your server still has the original stopped, never-booted 20261009 JAR-path failure:

```bash
sudo bash baobab-install-20261020.sh ./baobab-linux-wizard-20261020.zip --retire-failed-20261009
```

The narrow checker verifies the old unit, account, paths and lack of startup evidence. It prompts you to type `ARCHIVE FAILED INSTALL`, then moves recognized local resources into a private `/var/tmp/baobab-retired-20261009.*` archive. It does not delete PostgreSQL databases/users or change Nginx. The account/group are removed after their files and account metadata are archived. Keep that sensitive recovery archive protected.

If it refuses, inspect its reason; do not bypass its checks. A booted/running or unfamiliar deployment needs ordinary matched backup/migration/recovery. After successful retirement, run the new fresh-install command above with an empty dedicated database. Retirement and fresh installation are intentionally separate confirmations.

### Nginx

The wizard writes `.baobab/config/nginx-baobab.locations.conf`. Include it inside your existing Nginx `server` block, run `sudo nginx -t`, then reload only after validation. It does not rewrite your existing site. Proxy the whole `/baobab/` context, including API, Desk assets, portal assets, authorized files and WebSocket upgrades. Do not expose the uploads directory as an unprotected static alias.

See [NGINX-PREFIX-DEPLOYMENT.md](NGINX-PREFIX-DEPLOYMENT.md) for the full prefix and caching rules.

## Install a separate app on PostgreSQL

Use CLI **0.1.7 or newer** for PostgreSQL app installation. The original 20261020 framework bundle contains CLI 0.1.6; update the CLI only as described below, not by rerunning the fresh installer. The framework JAR and Task package do not need replacement for this fix.

Receive and verify Task separately. Pause Baobab users/external writers and obtain a separate empty `baobab_rehearsal_task` database from your DBA. You do not need to stop other applications sharing Nginx. Isolate external app jobs/integrations for rehearsal. The flags below confirm these precautions; they do not isolate external systems automatically.

Stage the verified ZIP in `.baobab/releases`, where the service account can read it. **Only installed, verified app directories belong directly inside `baobab-apps`**; do not create a `packages` subdirectory there. The CLI installs Task into `baobab-apps/baobab-task` itself:

```bash
sha256sum --strict --check task-release-20261018.zip.sha256
sudo install -d -o baobab -g baobab -m 750 /srv/baobab/.baobab/releases/task-packages
sudo install -o baobab -g baobab -m 600 ./task-release-20261018.zip /srv/baobab/.baobab/releases/task-packages/task-release-20261018.zip
```

```bash
baobab app install /srv/baobab/.baobab/releases/task-packages/task-release-20261018.zip \
  --writers-paused --side-effects-isolated \
  --rehearsal-db-url jdbc:postgresql://DB_HOST:5432/baobab_rehearsal_task \
  --rehearsal-db-user baobab
```

Supply the prompted rehearsal password. The CLI takes a matched backup, restores/rehearses separately, compares existing data, applies the exact app artifact and verifies the managed runtime before acceptance. Do not use the business DB as the rehearsal target. Review Task APIs/portal and business checks before releasing writers.

For a local PostgreSQL server, an administrator can create a new empty rehearsal database with `sudo -u postgres createdb --owner=YOUR_DB_ROLE --template=template0 baobab_rehearsal_task`. Replace the role with your configured PostgreSQL role, not a Baobab login. If the database already exists, inspect it; do not drop it blindly. Enter that role's database password when prompted. The CLI does not create databases or roles for you.

The PostgreSQL workflow prints a private external snapshot path, `/var/tmp/baobab-app-install-...` on Linux. Preserve it in your durable/off-host backup storage; host temporary-directory cleanup policies are not a retention policy. New-app historical SQL is allowed only through rehearsal and preservation checks; existing release updates retain their stricter static migration policy.

## Update CLI 0.1.6 after the PostgreSQL 14 probe failure

Receive `baobab_cli-0.1.7-py3-none-any.whl` and its trusted `.sha256` sidecar. From their directory, with no other CLI operation running:

```bash
sha256sum --strict --check baobab_cli-0.1.7-py3-none-any.whl.sha256
baobab stop
sudo /opt/baobab-cli/venv/bin/python -m pip install --no-deps ./baobab_cli-0.1.7-py3-none-any.whl
sudo chmod -R a+rX /opt/baobab-cli
baobab --version
```

Expect CLI 0.1.7. Dependencies are unchanged from 0.1.6, hence `--no-deps`. Retain the old wheel and dependency record for recovery. This updates the Python CLI only; it does not change the database, JAR, credentials, ports, Nginx or service policy. Do not rerun the framework installer.

The confirmed 0.1.6 failure was `Expecting value: line 1 column 1`, with `psql 14.24` returning no output for the transaction-wrapped SELECT. On that server the reported snapshot directory and maintenance marker were both absent, confirming failure before backup/rehearsal/migration. After updating the CLI, retry the same app command with writers still paused and the untouched empty rehearsal database. If a snapshot/maintenance marker does exist in another failure, inspect its phase instead of applying these assumptions or deleting it.

## Server deployment verified by the operator

On 2026-10-20 the operator confirmed core installation on Ubuntu 22.04.5 with Python 3.10.12, Java 17, systemd and Nginx 1.18.0. Installer output verified readiness and Desk HTTP 200, anonymous document API HTTP 401 and zero installed apps. The PostgreSQL client was 14.24; the remote database server version was not supplied.

Nginx access under `/baobab/` on the existing port 7000 listener was confirmed working after removing a duplicate server block. Keep one matching server block for the IP/listener, preserving existing non-Baobab routes.

On 2026-10-21 the operator confirmed successful installation of the separate Task release using CLI 0.1.7. The managed workflow completed with a matched backup and rehearsal evidence, using a separate empty PostgreSQL rehearsal database. Core was installed first with zero apps; Task and its portal were added through normal app management, not bundled with core.

### After installation

```bash
baobab status
baobab app list
```

Check that the runtime is healthy and Task is enabled. Open `http://SERVER_IP:NGINX_PORT/baobab/desk-ui/login` and `/baobab/task-portal/`. Both use workspace `default` and the account passwords chosen during installation. Use HTTPS or an SSH tunnel before sending passwords or sensitive records over an untrusted network.

Before releasing writers, sign in, create and edit a Task record, refresh to confirm persistence, and review it in Desk. Preserve the printed private snapshot directory in protected durable/off-host storage. No additional Nginx app route or manual restart is needed after successful managed installation.

This is an operator-confirmed installation on a real server, not a load test, an independent security assessment or proof of every business workflow. The PostgreSQL server version remains unrecorded; client 14.24 alone does not identify it. Disposable PostgreSQL compatibility and recovery tests are recorded separately in [the release notes](RELEASE-2026-10-20.md#cli-017-postgresql-compatibility-correction).

## App operations and updates

Read [CUSTOM-APP-MANAGEMENT.md](CUSTOM-APP-MANAGEMENT.md) for backup, uninstall, archival removal and matched recovery. Updating an existing app or only its portal is not a second fresh install. Framework/app replacement remains guarded and requires supported sequential transitions. H2 new-app rehearsal does not enable arbitrary H2 framework upgrades.

For configuration changes, edit external runtime properties or supported environment settings, then restart through the owning CLI/service. Keep source-only app configuration out of production; expose app properties deliberately. Always preserve configuration, secrets, app artifacts, database and uploaded files together for recovery.
