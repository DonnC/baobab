---
name: baobab-operations
description: Run Baobab on a server with Docker. Use when building or updating the image, choosing its apps, configuring properties or Nginx, branding a site, or backing up and recovering.
---

# Baobab operations

A server runs either the Docker image built from a clone (only Docker needed; `docs/operate/docker.mdx`) or a runtime folder with Java 25 on Linux, macOS or Windows: the `baobab-runtime-<version>.zip` attached to each release by `.github/workflows/release.yml` (no apps; it also carries the `baobab` command for projects), or `baobab build --layout DIR` from a clone (with its apps). Start it with `bin/baobab-server` or `bin\baobab-server.cmd`; settings in `config/baobab.properties` (shared with the image) or environment variables, database in `BAOBAB_DB_URL`, `BAOBAB_DB_USER`, `BAOBAB_DB_PASSWORD`. Redis beside it in `BAOBAB_REDIS_URL` (default `redis://127.0.0.1:6379`; `BAOBAB_REDIS_KEY_PREFIX`, `_TIMEOUT`, `_MAX_VALUE_SIZE`, `_MAX_TTL`): a server set to use Redis (`BAOBAB_REDIS_ENABLED`, true) does not start without it; `false` is for one local server only (memory, `BAOBAB_REDIS_MEMORY_MAX_ENTRIES`). Compose starts `redis:8` with the append-only file on a `redis` volume, so a Redis restart keeps people signed in; if Redis loses its data only sign-ins are lost, the database keeps the truth. `/actuator/health` includes Redis. The main settings also read `BAOBAB_SERVER_PORT`, `BAOBAB_CONTEXT_PATH`, `BAOBAB_FORWARD_HEADERS`, `BAOBAB_FILES_PATH`, `BAOBAB_PUBLIC_URL`, `BAOBAB_LOG_PATH`, `BAOBAB_APPS_PATH`, `BAOBAB_RUNTIME_MODE`, `BAOBAB_MCP_ENABLED`, `BAOBAB_SESSION_TIMEOUT`, upload sizes and `BAOBAB_HEAVY_REQUESTS_PER_MINUTE` (table in `docs/operate/configuration.mdx`, kept complete by `EnvironmentVariablesDocumentedTest`). Apps reach a runtime server as packages from `baobab app build`, installed with the folder's own `bin/baobab app install PACKAGE.zip`; `bin/baobab upgrade RUNTIME_ZIP` moves the folder to a newer download (backup first, old folder kept as `<name>-<old version>`). The server is started by `bin/baobab-server` or a service manager, never by the command (`baobab-cli` skill, Server folder). `docs/operate/runtime.mdx` is the guide.

Confirm with the user before stopping a production service or restoring.

## Which change, which command

| Change | Command |
| --- | --- |
| First start, or any change | `scripts/docker/up.sh` (generates the database password, builds `baobab:local`, starts Baobab and PostgreSQL) |
| Choose the apps in the image | `scripts/docker/up.sh --apps "task my-app"`, listing each app with the apps it needs |
| Another port | `scripts/docker/up.sh --port 8090` |
| A newer Baobab or app | Back up, `git pull` (in the app folder too), then `docker compose build --pull && docker compose up -d --wait` |
| Configuration | An environment variable in `compose.override.yaml`, then `docker compose up -d --wait` |
| Logs | `docker compose logs baobab --tail 100` |

The choices are kept in `.env`. Apps are part of the image: `baobab app install` and the other clone commands do not apply to a container. Leaving an app out of a later image stops it but keeps its data. To use another PostgreSQL server and Redis, run the image with `BAOBAB_DB_URL`, `BAOBAB_DB_USER`, `BAOBAB_DB_PASSWORD` (or `_FILE`) and `BAOBAB_REDIS_URL` and a volume at `/opt/baobab/.baobab`.

The image builds the apps with `baobab-cli/bin/baobab app install APP --no-sample-data` and `baobab build --layout /opt/baobab`, so an app that runs with `baobab up` builds into it the same way.

## Nginx and configuration

Keep Baobab's port on loopback and put Nginx with HTTPS in front. `docs/operate/configuration.mdx` has the locations to add to your `server {}` block, then:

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
server.forward-headers-strategy=native   # proxy listed in server.tomcat.remoteip.internal-proxies
```

Uploads are limited to 20 MB a file and 22 MB a request; `docs/operate/configuration.mdx` shows how to change it.

In Docker each property is an environment variable of the `baobab` service (capitals, dots as underscores, no dashes: `server.servlet.context-path` → `SERVER_SERVLET_CONTEXTPATH`), kept in `compose.override.yaml`. Restart the container after a change.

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
| `baobab.files.storage-provider` | Store new uploads go to (`filesystem`, or an app's `BaobabFileStorageProvider` key) |
| `baobab.branding.*` | Site product name, `#RRGGBB` brand and sidebar colours, logo, favicon, support link, "Powered by" line |

Never enable the H2 console on a server.

## System Settings

One record per workspace (Settings → System Settings), tabs Regional, Security (with Maintenance), Files, Housekeeping, Backups, Servers (settings only; Usage is the core web page `/system/usage`, Logs home). Empty fields keep the server's setting; workspaces can only tighten server limits. Regional sets the time zone `@today`, Today defaults, report schedules, deadlines and printouts use, and how Desk lists and printouts write dates and numbers. Files: smaller upload limit, blocked extensions, photo location removed on upload. Housekeeping (main workspace only, site-wide clean-up): days kept for exception logs, finished/failed jobs, report files, read notifications (`baobab.notifications.read-retention-days`, 90) and ended announcements (`banner-retention-days`, 14). Maintenance (Security tab) pauses changes for all but System Managers. Announcements are notifications: the Announcement document (Notifications home) or `.banner(..)` on the notification builder. Code reads `Baobab.settings()`; Desk reads `GET /api/system/settings` (regional, maintenance, file rules only). Other servers pick a change up within 30 seconds. See docs/operate/system-settings.mdx.

## Branding

Site defaults come from `baobab.branding.*` (`product-name`, `brand-color`, `sidebar-color`, `logo-url`, `logo-dark-url`, `favicon-url`, `support-url`, `show-powered-by`). A System Manager overrides them per workspace in Desk: Settings → Branding, one record always named `Branding`, with public PNG/JPEG/WebP uploads (ICO also for the favicon), `#RRGGBB` colours and http(s) links only. The sign-in page shows the workspace named by `baobab.branding.workspace` (default `default`); signed-in users see their own. `GET /api/branding` is public and returns the resolved values; signed out it ignores workspace headers. Portals can use it to match Desk. Do not add product names to UI strings; read them from `BrandingService` in Desk.

## Backup and recovery

Back up the database and the data volume together: the volume holds uploaded files and the site key that encrypts Secret fields (`.baobab/keys/`). Without the key, stored secrets cannot be read. Encrypt backups (`baobab backup --encrypt`, or set `BAOBAB_BACKUP_PASSPHRASE`) and keep the passphrase off the server. Rotate the key from Desk (**Users → Site key**) on a schedule or after an exposure; `docs/build/security.mdx` covers a lost or stolen key.

```bash
docker compose stop baobab
docker compose exec -T db pg_dump -U baobab -Fc baobab > baobab.dump
docker compose cp baobab:/opt/baobab/.baobab ./baobab-data
docker compose start baobab
```

`docs/operate/docker.mdx` has the restore. Start Baobab only when every restore command succeeded. There is no automatic way back from a new version: restore the backup. A server refuses to start when the database uses a key it lacks; servers of one site share the key folder or set `BAOBAB_SECRET_KEY`.

In a clone or runtime folder, `baobab backup` and `baobab restore FILE` do the same for H2 or PostgreSQL: one `.tar.zst` file with the whole database (parallel `pg_dump`) and the uploaded files new or changed since the previous backup (every file once a week, or with `--full`), and a restore that loads beside the current database and swaps in one step (the old one is kept). It changes the database, files and keys together or nothing. A backup is one moment: for large or busy databases add continuous WAL archiving (pgBackRest, Barman or the provider's point-in-time recovery); `baobab upgrade --no-backup` then skips the pre-upgrade backup.

Automatic backups: a running server backs the site up every day as a background job on the long queue (System Settings → Backups, main workspace: on by default, 01:00 in the site's time zone, keep 30 days and at least 3; **Back up now** for a System Manager after confirming their identity). Each day is claimed in `baobab_backup_run`, so one server of a site runs it. The `Backup` document (virtual, read-only, adapter `backups`, Logs home) lists kept backups from the destination plus queued/running/failed runs, newest first; EQ filters on name, state, made_by, uploaded_files, background_job; main-workspace System Managers only. Old backups go after the kept days, never one a kept backup needs; when the destination is short of room the oldest removable go first. Failures notify System Managers (`baobab.backup`, system and email) and are audited (`security.backup.made` / `.failed`). Server settings: `baobab.backup.enabled` (`BAOBAB_BACKUP_ENABLED`, true), `.folder` (`.baobab/backups`), `.destination` (`folder`, or the name of an app's `BaobabBackupDestination` bean such as S3), `.passphrase` (`BAOBAB_BACKUP_PASSPHRASE`), `.full-every-days` (7), `.check-cron`. Java: `Baobab.backups().status()` / `.backUpNow()`; REST `GET /api/system/backups`, `POST /api/system/backups/run`. A backup asked for in Desk reports its steps live to that person: `Baobab.progress("backup:<job>")`.

Backups hold sensitive data: keep them in protected off-host storage and rehearse recovery.

## Before accepting real data

- Authentication provider configured, and default passwords changed.
- HTTPS and a proxy in front; backend on loopback; Actuator blocked.
- PostgreSQL, with tested backups and a recovery drill.
- Several servers share one Redis (sessions, caches, locks, site events), one database, one files folder (`BAOBAB_FILES_PATH` on a shared mount, or another file store) and one site key (`BAOBAB_SECRET_KEY` or the same `.baobab/keys`). `BAOBAB_SCHEDULING_ENABLED=false` keeps jobs off the servers people use. System Settings → Servers, `Baobab.servers()` (`list()`, `problems()`, `thisServer()`) and `GET /api/system/servers` (main-workspace System Managers) list running servers and problems: different site keys (such a server refuses to start), unshared files folder (markers in `.servers/`), no server running jobs, mixed versions. `BAOBAB_REDIS_URL` also takes `redis-sentinel://s1:26379,s2:26379/0#name`.
- Roles, record scopes and field policies reviewed.
