---
name: baobab-operations
description: Deploy and run Baobab on servers. Use when building the installer, deploying to Linux, adding sites, configuring Nginx or properties, installing or updating apps and portals on a server, taking a newer release, upgrading the framework, or backing up and recovering.
---

# Baobab operations

Servers run compiled releases. They need no checkout, Maven or Node.js. Copy one file for the first deployment; everything after that is a `baobab` command.

Confirm with the user before stopping a production service, importing a release or restoring.

## Which change, which command

| Change | Command |
| --- | --- |
| First deployment | `sudo bash baobab-install.sh` |
| Another site | `sudo baobab site add NAME --port PORT` |
| An app the server lacks | `baobab app install RELEASE.zip` |
| **A newer version of an installed app, including migrations and portals** | `baobab app update RELEASE.zip` |
| Newer CLI, or a release for new sites | `sudo baobab release import baobab-install.sh` |
| Newer framework on a site | Guarded upgrade, below |
| Configuration | Edit `production.properties`, then `baobab restart` |

`app install` refuses an app that exists. Never unpack a release over a runtime. `baobab-install.sh` refuses an existing installation; `sudo bash baobab-install.sh --replace` removes every Baobab installation on the server, with its data, then installs fresh. Use it only when the user confirms the old data is not needed.

## Build and deploy

On a development machine, in a clone:

```bash
baobab release bundle
```

This writes `dist/baobab-install.sh`, the installer with the whole release inside. The name never changes; versions are inside. Copy that one file to the server.

Server requirements: Java 25+, Python 3.10+ with venv, systemd, sudo, registry access for CLI dependencies, and an empty PostgreSQL database per site with matching `psql`, `pg_dump`, `pg_restore`, or H2 for evaluation. The installer checks but never installs OS packages.

```bash
sudo apt-get install openjdk-25-jre-headless python3 python3-venv apache2-utils sudo curl
sudo bash baobab-install.sh --check     # Changes nothing
sudo bash baobab-install.sh
sudo bash baobab-install.sh --replace   # Removes any old installation and its data first
```

It asks for the database and passwords (12 to 72 characters) for `admin@baobab.local` and `developer@baobab.local`, then creates the account and service, and starts Baobab. `--port` and `--context-path` change the address. `--user --prefix DIR` installs without systemd or sudo.

| Resource | Path |
| --- | --- |
| Runtime | `/srv/baobab` |
| CLI | `/opt/baobab-cli`, `/usr/local/bin/baobab` |
| Configuration | `/srv/baobab/.baobab/production.properties` |
| Secrets | `/srv/baobab/.baobab/config/secrets.json` |
| Nginx snippet | `/srv/baobab/.baobab/config/nginx-baobab.locations.conf` |
| Service | `baobab.service` |
| Address | `127.0.0.1:8081/baobab` |
| Kept release | `/var/lib/baobab/release` |

Check with `baobab status --check` and `baobab app list`.

For a trial on Windows, install in Ubuntu on WSL: `bash baobab-install.sh --user --prefix "$HOME/baobab-wsl"`. Copy the file into Ubuntu's filesystem, not `/mnt/c`. A user-mode install does not start at boot.

## Sites

A site is a complete separate installation.

```bash
sudo baobab site add acme --port 8082
baobab site list
baobab-acme status
```

This creates the `baobab-acme` account and service, `/srv/baobab-acme`, `/opt/baobab-cli-acme` and the `baobab-acme` command. It refuses a name, port or database in use. Each site has its own empty database, its own apps and its own updates, so **use that site's command and paths** for everything. Each site's Nginx snippet goes in that site's `server {}` block.

## Nginx and configuration

Baobab listens on loopback. Include the generated snippet in your `server {}` block, then:

```bash
sudo nginx -t && sudo systemctl reload nginx
```

Do not strip `/baobab`, do not rewrite HTML with `sub_filter`, keep the backend port private, block `/baobab/actuator`, forward WebSocket upgrades, and configure HTTPS before real use. Adding a portal needs no new location. A "conflicting server name" warning means the locations are in an ignored duplicate block.

| Purpose | URL |
| --- | --- |
| Desk | `/baobab/desk-ui/login` |
| Portals | `/baobab/<prefix>/` |
| API | `/baobab/api/...` |
| Public files | `/baobab/files/public/...` |
| Private files | `/baobab/api/core/files/...` |

```properties
server.address=127.0.0.1
server.port=8081
server.servlet.context-path=/baobab
server.forward-headers-strategy=framework
```

Uploads are limited to 20 MB a file and 22 MB a request; `docs/operate/configuration.mdx` shows how to change it.

Keep datasource settings consistent with the managed configuration, because backup and upgrade read them. After a change: `baobab restart`, `baobab status`, `baobab logs --lines 100`.

Useful settings:

| Property | Purpose |
| --- | --- |
| `baobab.schema.skip-unchanged` | `false` runs every changelog on each start, for diagnosis |
| `spring.session.timeout` | Idle session length (15m) |
| `baobab.security.sessions.max-lifetime` | Longest session (12h) |
| `baobab.security.sso.issuer` | The server's public address, for applications that sign people in through Baobab |
| `baobab.realtime.allowed-origins` | Extra WebSocket origins |
| `baobab.scheduling.enabled=false` | Stops jobs on this server |
| `baobab.files.root-path` | Upload location |
| `baobab.branding.*` | Site product name, `#RRGGBB` brand and sidebar colours, logo, favicon, support link, "Powered by" line |

Never enable the H2 console on a server.

## Branding

Site defaults come from `baobab.branding.*` (`product-name`, `brand-color`, `sidebar-color`, `logo-url`, `logo-dark-url`, `favicon-url`, `support-url`, `show-powered-by`). A System Manager overrides them per workspace in Desk: Settings → Branding, one record always named `Branding`, with public PNG/JPEG/WebP uploads (ICO also for the favicon), `#RRGGBB` colours and http(s) links only. The sign-in page shows the workspace named by `baobab.branding.workspace` (default `default`); signed-in users see their own. `GET /api/branding` is public and returns the resolved values; signed out it ignores workspace headers. Portals can use it to match Desk. Do not add product names to UI strings; read them from `BrandingService` in Desk.

## Install an app

Build in a clone with `baobab release app`, then stage it where the service account can read it:

```bash
sudo install -d -o baobab -g baobab -m 750 /srv/baobab/.baobab/releases
sudo install -o baobab -g baobab -m 600 ./task-release.zip /srv/baobab/.baobab/releases/
```

On PostgreSQL, first pause traffic and external writers and isolate jobs and integrations. The flags record that you did so; they do not do it for you.

```bash
baobab app install /srv/baobab/.baobab/releases/task-release.zip \
  --writers-paused --side-effects-isolated
```

With `CREATEDB`, the CLI creates and drops a `baobab_rehearsal_<app>_<id>` database. A failure keeps it and prints its name. Without `CREATEDB`:

```bash
sudo -u postgres createdb --owner=baobab --template=template0 baobab_rehearsal_task
baobab app install /srv/baobab/.baobab/releases/task-release.zip \
  --writers-paused --side-effects-isolated \
  --rehearsal-db-url jdbc:postgresql://127.0.0.1:5432/baobab_rehearsal_task \
  --rehearsal-db-user baobab
```

On local H2, `baobab app install /absolute/path/task-release.zip` rehearses on a clone of the database.

Dependency, library and permission checks run before anything stops. Apps are trusted code, so install only what you trust.

## Update an app

One command, with or without new migrations or portal changes. Everything travels in the ZIP:

```bash
baobab app update /srv/baobab/.baobab/releases/task-release.zip --writers-paused --side-effects-isolated
```

It takes the same `--rehearsal-db-url` and `--rehearsal-db-user`. It checks dependencies and libraries, stops the runtime, takes a matched backup, rehearses on a copy, compares data, applies, and reopens access. If rehearsal fails, nothing live changed.

Requirements:

- **PostgreSQL only.** H2 runtimes can install but not update an app.
- **Migrations are added, never edited**, and must be additive. See `baobab-documents`.
- **Update required apps first** when constraints change.
- **Per site:** `baobab-acme app update ...`.

Refusals such as "Executed migration history must remain append-only" mean a changed migration: restore it and add a new one. There is no force option.

In a clone there is no `app update`: pull the app's changes, then `baobab up` or `baobab dev`. Migrations run at startup.

Web Pages shipped in an app are insert-only, so an update does not change saved pages.

## Upgrade the framework

Guarded and additive. Runs on PostgreSQL. Take the newer installer first:

```bash
sudo baobab release import baobab-install.sh
baobab release upgrade identity --target /srv/baobab
baobab stop
```

The publisher supplies a contract binding the exact installation, the next epoch and the package bytes:

```json
{
  "format": "baobab-upgrade-v1", "policy": "additive-only", "side_effects": "isolated",
  "source": "<fingerprint from identity>", "from_epoch": 0, "to_epoch": 1,
  "targets": [{"kind": "server", "sha256": "<package sha256>"}]
}
```

Writing one by hand does not make a transition supported. Then, with a private directory outside the runtime and a non-existent snapshot path:

```bash
baobab release upgrade prepare --target /srv/baobab \
  --contract /srv/releases/upgrade-contract.json \
  --package /var/lib/baobab/release/server-release.zip \
  --snapshot /srv/baobab-upgrades/step-001 --writers-paused

baobab release upgrade rehearse --snapshot /srv/baobab-upgrades/step-001 \
  --scratch-url jdbc:postgresql://127.0.0.1:5432/baobab_rehearsal_step001 \
  --scratch-user baobab --side-effects-isolated

baobab release upgrade apply --target /srv/baobab \
  --snapshot /srv/baobab-upgrades/step-001 --writers-paused

baobab release upgrade accept --target /srv/baobab \
  --snapshot /srv/baobab-upgrades/step-001 --writers-paused
```

Repeat `--package` for coordinated packages. Passwords are prompted, or read from `BAOBAB_UPGRADE_SCRATCH_PASSWORD` and `BAOBAB_UPGRADE_RECOVERY_PASSWORD`; never pass them as arguments.

| Step | Effect |
| --- | --- |
| `identity` | Prints the fingerprint and epoch |
| `prepare` | Requires a stopped runtime; captures the matched backup |
| `rehearse` | Restores into an empty database, runs candidates on a copy, compares |
| `apply` | Applies only rehearsed bytes; maintenance stays on |
| `accept` | Starts the service gated, compares again, removes the marker |
| `restore` | Restores into a new folder and empty database, left stopped |

An upgrade is refused if an existing row changes or disappears, a column's type, default or nullability changes, a constraint is dropped, a sequence goes backwards, or executed migrations are rewritten. New columns are fine.

During an upgrade, a maintenance marker gates HTTP and jobs, and normal `start` is refused until `accept`.

If `rehearse` fails, nothing changed. If `apply` or `accept` fails, maintenance stays on and migrations are not undone: **restore from the snapshot; do not swap JARs back.**

Follow intermediate releases in order; A to B and B to C do not establish A to C.

The guard does not check triggers, views, grants, performance or business correctness, does not stop your proxy or schedulers, and supports local files only. The datasource must be one canonical JDBC URL.

## Backup and recovery

```bash
baobab stop
baobab backup create
baobab backup restore /path/snapshot-UUID --target /new/recovery/runtime   # after a failure: delete the folder, empty the database, run again
```

A snapshot covers the runtime, database, configuration and files. For PostgreSQL also pass `--recovery-db-url` and `--recovery-db-user` for an empty `baobab_recovery_*` database. Recovery is left stopped.

The server creates the site key that encrypts Secret fields (`.baobab/keys/site.key`) on first start. Snapshots, guarded-upgrade snapshots and clone backups include the key folder and restore it, so store them as securely as the database. `baobab backup verify PATH` checks a backup and its keys without restoring. A server refuses to start when the database uses a key it lacks; servers of one site share the key folder or set `BAOBAB_SECRET_KEY`.

Guarded snapshots restore differently, and never over the original:

```bash
baobab release upgrade restore --snapshot /srv/baobab-upgrades/step-001 \
  --target /srv/baobab-recovered \
  --recovery-url jdbc:postgresql://127.0.0.1:5432/baobab_recovery_step001 \
  --recovery-user baobab
```

Then configure the port and ownership, verify grants and business operations, and switch the proxy deliberately. Restores use `--no-owner --no-privileges`, so reinstate grants. Reconcile any writes made after the snapshot.

Snapshots hold sensitive data. PostgreSQL evidence is written to the printed path, usually `/var/tmp/baobab-app-install-...`; copy it to protected off-host storage. Rehearse recovery; an untested backup is a hope.

## Before accepting real data

- Authentication provider configured, and default passwords changed.
- HTTPS and a proxy in front; backend on loopback; Actuator blocked.
- PostgreSQL, with tested backups and a recovery drill.
- Sessions in `jdbc` if more than one server.
- Roles, record scopes and field policies reviewed.
