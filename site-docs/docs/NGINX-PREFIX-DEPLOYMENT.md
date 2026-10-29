# Nginx configuration

Nginx proxies Desk, APIs, portals, files and WebSockets under `/baobab/`. Keep the backend on loopback and add Baobab's locations to your existing site.

## Runtime settings

Set these properties in `/srv/baobab/.baobab/production.properties`, then run `baobab restart`:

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

Keep **one** server block matching your IP and listener. Merge Baobab's locations into it; do not append a duplicate full server block. Nginx can report `conflicting server name ... ignored` even when its syntax check succeeds, leaving the old block to return 404.

Retain your existing listener and application locations. Add these locations manually or include the installer's generated snippet, not both.

```nginx
# Define once in http context, outside server {}.
map $http_upgrade $baobab_connection_upgrade {
    default upgrade;
    ''      close;
}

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
        proxy_set_header Upgrade $http_upgrade;
        proxy_set_header Connection $baobab_connection_upgrade;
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
to Baobab. Upgrade headers enable WebSocket transport; application authentication and real-time acceptance still require separate tests.

## Verify before inviting users

```bash
baobab status
baobab status --check --target /srv/baobab
curl --fail http://127.0.0.1:8081/baobab/actuator/health/readiness
curl -I http://<ip>:8088/baobab/desk-ui/login
curl -I http://<ip>:8088/baobab/task-portal/
```

Anonymous document API calls must return 401. In a browser check login, deep-link
refresh, JS/CSS loading, Task creation/editing, and both public/private uploads
and downloads. API and asset requests must stay under `/baobab`, with no doubled
prefix. The two initial users are seeded on every fresh installation; this does
not enable known demo passwords in production. The wizard configures local authentication; use your chosen passwords or your explicitly configured custom provider.

Use TLS, even with an IP address (an appropriate IP certificate/private CA is an
option), or a trusted encrypted tunnel/VPN. Plain HTTP exposes passwords/tokens;
do not send real credentials or sensitive KYC/customer data over it.
