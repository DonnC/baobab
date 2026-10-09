# Nginx deployment at an IP address and `/baobab`

Use the new CLI **0.1.2** (Python **3.10 or newer**, currently patched release
recommended). No DNS name is required. Java serves the compiled Desk and installed
custom portals; Nginx proxies them along with the API and files. Do not start an
Angular development server or build source on the deployment host.

## Install or update the correct CLI

Start with [the ZIP-to-install/update runbook](INSTALLER-AND-UPDATES.md) for
receiving, extraction, checksums, service account, authentication and backups.
Its framework/app/portal and sequential-upgrade sections are the operational
procedure; this document supplies detailed proxy configuration. The older
`baobab-linux-prefix-20261005.zip` predates the wizard/local-auth release.
The CLI example below assumes a verified release has been staged in the readable
`BAOBAB_RELEASE_DIR` as described in that runbook.

```bash
cd "$BAOBAB_RELEASE_DIR"
sha256sum --check SHA256SUMS
sudo /opt/baobab-cli/venv/bin/python -m pip install --upgrade \
  ./cli/baobab_cli-0.1.2-py3-none-any.whl
sudo chmod -R a+rX /opt/baobab-cli
/opt/baobab-cli/venv/bin/baobab --version
command -v baobab
baobab --version
baobab runtime --help
baobab start --help
```

Both version commands must show **0.1.2** and the intended interpreter. If they
disagree, inspect `type -a baobab`, your symlink and PATH, then run `hash -r`.
Updating an unrelated Python environment does not update the executable in PATH.
If the old venv uses Python below 3.10, create a new dedicated venv using a
supported interpreter and install the wheel there; do not overwrite a running
service's environment. No dependency on Python 3.11 is intended.

Stop the current runtime through its actual owner before replacing JARs. Back up
database, `.baobab`, installed app resources and external config first. For a
fresh installation, use `release setup` then `release install --no-restart`.
For an existing compiled installation on CLI 0.1.4, use
[guarded additive upgrades](DATA-SAFE-UPGRADES.md), not those fresh-install commands.
Rehearsal, matched backup and data checks are required before replacing releases.
An interrupted *developer build* is not a release: transfer only complete files with
matching checksums. The example below is for a fresh, not-yet-running installation.

```bash
cd /srv/baobab
baobab stop
baobab release setup "$BAOBAB_RELEASE_DIR/server-release.zip" --target /srv/baobab
baobab app install "$BAOBAB_RELEASE_DIR/task-release.zip" --no-restart
baobab runtime configure --port 8081 --context-path /baobab
```

Run runtime commands as the account that owns the directory. If using systemd,
first stop the unit using authorized service permissions. Set both the saved
operator context path above **and** this property in
`/srv/baobab/.baobab/production.properties`:

```properties
server.servlet.context-path=/baobab
server.address=127.0.0.1
server.port=8081
server.forward-headers-strategy=framework
spring.servlet.multipart.max-file-size=20MB
spring.servlet.multipart.max-request-size=22MB
```

CLI-owned startup passes its saved context path explicitly. Systemd reads the
external properties through the documented unit; do not add conflicting command
line overrides. Restart after config changes. Keep the backend bound to loopback:
only the trusted local proxy should supply forwarding headers. Restrict database
and backend ports with the host firewall.

## Add an Nginx location to your existing server

Example external listener is **8088**; retain your actual listener and other
locations. Replace `8081` if using a different Java port.

```nginx
server {
    listen 8088;
    server_name _;

    location = /baobab { return 302 /baobab/desk-ui/login; }
    location = /baobab/ { return 302 /baobab/desk-ui/login; }

    # Readiness is for local operations, not the public proxy.
    location = /baobab/actuator { return 404; }
    location ^~ /baobab/actuator/ { return 404; }

    location ^~ /baobab/ {
        # No URI or trailing slash: preserve /baobab/... for Spring.
        proxy_pass http://127.0.0.1:8081;
        proxy_http_version 1.1;
        proxy_set_header Host $http_host;
        proxy_set_header X-Forwarded-Host $http_host;
        proxy_set_header X-Forwarded-Proto $scheme;
        proxy_set_header X-Forwarded-Port $server_port;
        proxy_set_header X-Forwarded-For $remote_addr;
        proxy_set_header X-Real-IP $remote_addr;
        proxy_set_header X-Forwarded-Prefix "";
        proxy_set_header Forwarded "";
        proxy_set_header Connection "";
        client_max_body_size 22m;
        proxy_connect_timeout 10s;
        proxy_read_timeout 90s;
        proxy_send_timeout 90s;
        proxy_cache off;
    }
}
```

If adding this block inside an existing `server`, omit its outer wrapper/listen.
Validate first with `sudo nginx -t`, then `sudo systemctl reload nginx`.
The URI-preserving behavior is specified in the
[Nginx proxy_pass documentation](https://nginx.org/en/docs/http/ngx_http_proxy_module.html#proxy_pass).
Do **not** strip `/baobab` or use HTML `sub_filter`. Baobab rewrites only served
index HTML to set the Angular base and shared SDK API mount; built JS/CSS stays
unchanged. Custom portals using the shared SDK inherit the prefix automatically.
Any hand-written absolute URLs in custom code must still respect the mount.

## Frontends, uploads and private media

Expected routes:

| Purpose | URL |
| --- | --- |
| Desk | `http://<ip>:8088/baobab/desk-ui/login` |
| Task portal | `http://<ip>:8088/baobab/task-portal/` |
| API | `/baobab/api/...` |
| Public files | `/baobab/files/public/...` |
| Private file content/download | `/baobab/api/core/files/...` |

Do not `alias` the runtime, `.baobab/files`, database files or private upload
directory in Nginx. Private downloads must pass Baobab authentication/permissions;
public files are deliberately public. Back up file storage together with its
database descriptors. Generated request-time file links include the prefix.
An explicitly configured public CDN base URL remains an override and must be
configured to serve the correct public-file path.

The upload limit above allows a 20MB file plus multipart overhead. Match it to
your actual requirements; Nginx can reject an upload before Java sees it.
Leave API, HTML entry points and private responses uncached. Hashed frontend
assets may later get explicit immutable caching, but do not blanket-cache this
location or all media. Standard HTTP downloads/range handling remain delegated
to Baobab. This HTTP config does not claim authenticated WebSocket support.

## Verify before inviting users

```bash
cd /srv/baobab
baobab start
baobab status
baobab release status --target /srv/baobab
curl --fail http://127.0.0.1:8081/baobab/actuator/health/readiness
curl -I http://<ip>:8088/baobab/desk-ui/login
curl -I http://<ip>:8088/baobab/task-portal/
```

Anonymous document API calls must return 401. In a browser check login, deep-link
refresh, JS/CSS loading, Task creation/editing, and both public/private uploads
and downloads. API and asset requests must stay under `/baobab`, with no doubled
prefix. The two initial users are seeded on every fresh installation; this does
not enable known demo passwords in production. Configure your authentication
provider before expecting login to work.

Use TLS, even with an IP address (an appropriate IP certificate/private CA is an
option), or a trusted encrypted tunnel/VPN. Plain HTTP exposes passwords/tokens;
do not send real credentials or sensitive KYC/customer data over it.
Server-side build verification is functional verification, not a new performance
benchmark or production-capacity certification.
