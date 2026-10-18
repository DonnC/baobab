# Fresh framework installation on WSL and Linux

Baobab starts with **no custom apps**. It seeds the protected admin and editable test account. Task and its portal are separate app releases installed only after core setup succeeds.

## Receive the files

Receive these matching framework files through a trusted channel:

- `baobab-linux-wizard-20261018.zip`
- `baobab-linux-wizard-20261018.zip.sha256`
- `baobab-install-20261018.sh`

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
bash baobab-install-20261018.sh ./baobab-linux-wizard-20261018.zip \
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
scp baobab-linux-wizard-20261018.zip baobab-linux-wizard-20261018.zip.sha256 baobab-install-20261018.sh operator@SERVER_IP:/home/operator/
ssh operator@SERVER_IP
```

Inside Linux, start in that received-files directory. Java 17+, Python 3.10+ with venv/ensurepip, systemd, sudo/polkit and other reported tools must exist. PostgreSQL needs an **empty dedicated** database and `psql`/`pg_dump` client tools. The wizard never installs PostgreSQL or Java for you.

```bash
cd /home/operator
sudo bash baobab-install-20261018.sh ./baobab-linux-wizard-20261018.zip --check
sudo bash baobab-install-20261018.sh ./baobab-linux-wizard-20261018.zip
```

The wizard creates the `baobab` system user/group with a non-login shell and runtime home `/srv/baobab`. Do not manually create the account first. It installs the CLI under `/opt/baobab-cli` and exposes `baobab` through `/usr/local/bin`. It configures a service running the correct `/srv/baobab/runtime/server.jar`, not the old extra `server/` path.

Select PostgreSQL and enter the dedicated database settings, then choose the two initial account passwords. Keep passwords private. The launcher loads managed secrets without putting the DB password on Java's command line. The application runs under `/baobab` on loopback 8081. Initial core setup has zero custom apps:

```bash
baobab status
baobab app list
baobab logs --lines 100
```

Use SSH port forwarding for initial browser access or configure Nginx/TLS before exposing login. Loopback `127.0.0.1` from your laptop is not the remote server.

The installed launcher enters its own runtime before executing the CLI. You can run these commands from your normal shell without changing into the private `/srv/baobab` directory. On the server it uses `sudo -u baobab`; your operator account needs the corresponding sudo permission. The service account remains non-login.

### Previous failed server installation

Do not rerun a fresh installer blindly over `/srv/baobab` or manually delete its files. If your server still has the original stopped, never-booted 20261009 JAR-path failure:

```bash
sudo bash baobab-install-20261018.sh ./baobab-linux-wizard-20261018.zip --retire-failed-20261009
```

The narrow checker verifies the old unit, account, paths and lack of startup evidence. It prompts you to type `ARCHIVE FAILED INSTALL`, then moves recognized local resources into a private `/var/tmp/baobab-retired-20261009.*` archive. It does not delete PostgreSQL databases/users or change Nginx. The account/group are removed after their files and account metadata are archived. Keep that sensitive recovery archive protected.

If it refuses, inspect its reason; do not bypass its checks. A booted/running or unfamiliar deployment needs ordinary matched backup/migration/recovery. After successful retirement, run the new fresh-install command above with an empty dedicated database. Retirement and fresh installation are intentionally separate confirmations.

### Nginx

The wizard writes `.baobab/config/nginx-baobab.locations.conf`. Include it inside your existing Nginx `server` block, run `sudo nginx -t`, then reload only after validation. It does not rewrite your existing site. Proxy the whole `/baobab/` context, including API, Desk assets, portal assets, authorized files and WebSocket upgrades. Do not expose the uploads directory as an unprotected static alias.

See [NGINX-PREFIX-DEPLOYMENT.md](NGINX-PREFIX-DEPLOYMENT.md) for the full prefix and caching rules.

## Install a separate app on PostgreSQL

Receive and verify Task separately. Pause proxy/external writers and obtain a separate empty `baobab_rehearsal_task` database from your DBA. Isolate external app jobs/integrations for rehearsal. Stage the verified ZIP so the service account can read it; files inside your private SSH home may not be accessible to `baobab`:

```bash
sha256sum --strict --check task-release-20261018.zip.sha256
sudo install -d -o baobab -g baobab -m 750 /srv/baobab-inbox
sudo install -o baobab -g baobab -m 600 ./task-release-20261018.zip /srv/baobab-inbox/task-release-20261018.zip
```

```bash
baobab app install /srv/baobab-inbox/task-release-20261018.zip \
  --writers-paused --side-effects-isolated \
  --rehearsal-db-url jdbc:postgresql://DB_HOST:5432/baobab_rehearsal_task \
  --rehearsal-db-user baobab
```

Supply the prompted rehearsal password. The CLI takes a matched backup, restores/rehearses separately, compares existing data, applies the exact app artifact and verifies the managed runtime before acceptance. Do not use the business DB as the rehearsal target. Review Task APIs/portal and business checks before releasing writers.

The PostgreSQL workflow prints a private external snapshot path, `/var/tmp/baobab-app-install-...` on Linux. Preserve it in your durable/off-host backup storage; host temporary-directory cleanup policies are not a retention policy. New-app historical SQL is allowed only through rehearsal and preservation checks; existing release updates retain their stricter static migration policy.

## App operations and updates

Read [CUSTOM-APP-MANAGEMENT.md](CUSTOM-APP-MANAGEMENT.md) for backup, uninstall, archival removal and matched recovery. Updating an existing app or only its portal is not a second fresh install. Framework/app replacement remains guarded and requires supported sequential transitions. H2 new-app rehearsal does not enable arbitrary H2 framework upgrades.

For configuration changes, edit external runtime properties or supported environment settings, then restart through the owning CLI/service. Keep source-only app configuration out of production; expose app properties deliberately. Always preserve configuration, secrets, app artifacts, database and uploaded files together for recovery.
