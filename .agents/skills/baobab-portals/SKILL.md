---
name: baobab-portals
description: Build custom frontends on Baobab. Use when creating an Angular, React or Vue portal in an app, using @baobab/portal-sdk, registering or staging a build, opening a public guest route, creating Web Pages, or choosing between Desk, a Web Page and a portal.
---

# Baobab portals and Web Pages

## Choose the surface

| Need | Use |
| --- | --- |
| Standard CRUD and authoring | Desk forms |
| Small trusted HTML and script page | Web Page |
| Larger typed frontend with routing and tooling | Portal |
| Guest submission or approval decision | A scoped server command, with any frontend |

Portals are static browser builds. There is no server-side rendering. They are served by the same server, need no extra Nginx route, and run same-origin, so they share the host's trust. Untrusted third-party code needs a separate boundary.

To match the site's look, read the public `GET /api/branding` (product name, brand and sidebar colours, logo, favicon, support link). See the operations skill.

## Create a portal

With the owning app installed, from the clone:

```bash
baobab portal create --app task --name customer --path /customer
baobab portal dev --app task --name customer --port 4300 --backend http://127.0.0.1:8080
```

This scaffolds Angular, Tailwind and linked `@baobab/portal-sdk`, `@baobab/ui` and `@baobab/ui-angular` under `portals/customer`. Build pages from the shared components (`bb-page-header`, `bb-dialog`, `bb-menu`, `BbOverlay`, `bb-status-badge`, `bb-datetime`, `bb-avatar`, `bb-empty-state`, `bb-icon`) and classes (`bb-btn`, `bb-input`, `bb-select`, `bb-card`, `bb-table`) before writing your own; rebrand by overriding `--bb-` variables. `desk/projects/ui-angular/README.md` lists them. `portal dev` serves `http://127.0.0.1:4300/customer/` and proxies `/api/**` and `/files/**` to a backend that must already be running. It is hot-reload tooling only.

Mounts are lowercase paths such as `/customer` or `/partners/supplier`. They cannot overlap, and cannot start with a reserved root: `api`, `desk`, `desk-ui`, `login`, `signup`, `files`, `actuator`, `ws`, `baobab-ws`, `error`, `h2-console`, `swagger-ui`, `v3`.

Other commands: `portal install`, `portal install --update-lock`, `portal build`, `portal test`, `portal format`, `portal configure`, `portal e2e` (the portal's own `e2e` npm script), `portal sdk-test`.

## Existing frontends

An Angular project already inside the app:

```bash
baobab portal register --app task --name customer --path /customer \
  --source baobab-apps/baobab-task/portals/customer
baobab portal configure --app task --name customer     # Adds the SDK and Tailwind; keeps your source
```

React, Vue or any SPA: build with `<base href="/customer/">` and a matching router basename, then stage the output:

```bash
baobab portal stage --app task --name customer --directory path/to/browser-build
```

`portal dev` and `portal build` are Angular-only; `stage` takes any static build. Staging replaces the previous build.

## Manifest

`src/main/resources/baobab/portals.json`:

```json
{
  "version": 1,
  "portals": [
    {"id": "customer", "prefix": "/customer", "source": "portals/customer", "metadata": {}}
  ]
}
```

`source` is for the CLI; the server reads staged files from `baobab/portals/<id>/`. `metadata` is visible to browsers, so keep credentials out.

The registry is read at startup, so a new portal needs a restart. `baobab release app` builds registered portals into the ZIP.

## URLs

| Where | Portal URL |
| --- | --- |
| Clone | `http://127.0.0.1:8080/task-portal/` |
| Server | `/baobab/task-portal/` |

The server rewrites the HTML base and injects a `baobab-base-path` meta tag, which the SDK reads. Do not hardcode `/baobab`. Hand-written absolute URLs must honour that value.

Unknown routes fall back to `index.html` for deep links; missing JS, CSS or images return 404. Files with a build hash in their name are cached for a year; `index.html` is `no-cache`, so a redeploy reaches users on the next visit.

## Portal SDK

```typescript
import { BaobabApi, BaobabApiError } from '@baobab/portal-sdk';

const api = new BaobabApi('default');              // The tenant
const user = await api.login(email, password);
const task = await api.getDocument<MyTask>('Task', 'TSK-2026-00001');
await api.saveDocument('Task', 'TSK-2026-00001', { status: 'Done' });
const page = await api.request<MyTask[]>('/api/document/Task?limit=20&offset=0');
const summary = await api.request<MySummary>('/api/my-app/summary');
await api.logout();
```

| Member | Purpose |
| --- | --- |
| `new BaobabApi(tenant, baseUrl?)` | `baseUrl` defaults from `baobab-base-path` |
| `user` | The signed-in `BaobabUser`, or null |
| `login(username, password)`, `logout()`, `clearSession()` | Session |
| `request<T>(path, options?)` | Any API path; multipart supported |
| `getDocument<T>(document, name)` | Read |
| `saveDocument<T>(document, name, data)` | Update |

Errors throw `BaobabApiError` with `status` and `details`; show `details.detail`, act on `details.code`.

Important behaviour:

- The token lives in memory only and requests send no cookies. **A page reload signs the user out** unless the portal handles it. Portal and Desk sign-ins are separate.
- Create, list and delete go through `request`.
- The SDK does not bypass permissions, and has no offline storage.
- A deployed bundle holds a compiled snapshot of the SDK. Rebuild portals after updating it.

Import the SDK rather than copying an API client. It is transport, not the Desk form renderer. Vant components are reusable Angular components, but the Desk wrapper and script bridge are not a supported portal package, so a portal integrates Vant deliberately or builds its own forms.

## Backend for a portal

A portal should call app-owned endpoints, not generic CRUD, when ownership matters. Compare `TaskPortalController` and `TaskPortalReadModel` in the Task app.

```java
@RestController
@RequestMapping("/api/task/portal")
@PreAuthorize("hasPermission('Task', 'READ') and hasPermission('Project', 'READ')")
public class TaskPortalController {
    // ...
}
```

A read model with its own SQL limits it with `Baobab.readable(type)`, so scopes, shares and field policies apply (see `baobab-data-access`).

Portal users are ordinary users with roles. Give customers narrow roles and a record scope.

Use realtime with `/baobab-ws?tenant=<id>`. See `baobab-background-work`.

## Guest access

Serving a page publicly grants no document access. Every app route requires sign-in by default, so an app opens a narrow route with its own Spring Security filter chain:

```java
@Bean
@Order(0)
SecurityFilterChain guestEnquiries(HttpSecurity http) throws Exception {
    return http.securityMatcher("/api/expenses/guest/**")
            .csrf(AbstractHttpConfigurer::disable)
            .authorizeHttpRequests(auth -> auth.anyRequest().permitAll())
            .build();
}
```

The request runs as `anonymous`, with no permissions, in the tenant named by `X-Baobab-Tenant` or `default`. Everything else stays protected.

- **Set the tenant on the server.** A guest controls that header. Pass a fixed tenant to `TenantContext.callAs(TenantContext.system(tenant), ...)`.
- Validate every field and accept only named fields, never a whole document.
- Add abuse controls: rate limits, size limits, a challenge.
- Never make generic CRUD public or rely on hidden fields.
- Internal users then process submissions through authorized services.

## Web Pages

A `WebPage` document with a route, HTML, styles and script. Edit in Desk, or ship in the app at `resources/baobab/web-pages/<name>.webpage.json`:

```json
{
  "title": "Task Operations Overview",
  "module": "task",
  "route_path": "/task/operations-overview",
  "enabled": true,
  "is_public": false,
  "template": "<section>...</section>",
  "styles": ".x { color: #0f172a }",
  "script": "const tasks = await baobab.list('Task', { limit: 20 });"
}
```

Resolved through `/api/web-pages/resolve?path=...` and, for `is_public` pages, `/api/web-pages/public/resolve?path=...`. Private pages check module access or WebPage read. A public page publishes the shell, not anonymous document access.

The script runs with `baobab`, `host`, `page` and `metadata`, inside an async function.

| `baobab` | |
| --- | --- |
| `get_doc(type, name)` | Read |
| `list(type, options)` | `{ limit, offset, filters }`, or `list(type, limit, offset, filters)` |
| `create_doc`, `update_doc`, `delete_doc` | Write |
| `call_method(type, name, method, args)` | Call a `@BaobabMethod` |
| `navigate(path)`, `msgprint`, `notify`, `today`, `now`, `context` | Utilities |

`page` has its root, query helpers, `html(value)`, an abort `signal` and `onCleanup`:

```javascript
const response = await fetch(url, { signal: page.signal });
page.onCleanup(() => { /* Remove listeners */ });
```

Scripts run through `new Function`, same-origin and unsandboxed, so page authors are trusted publishers. Escape record text when building HTML, and keep credentials out of templates.

**App-shipped pages are insert-only.** Startup seeds a page only if missing, and keeps tenant edits. Updating the file in a release does not change saved pages. Decide up front whether a page is managed source or a tenant fork.

## Ship

```bash
baobab release app task --output dist/task-release.zip
```

A portal ships inside its app's ZIP, so frontend, API and manifest move together. To deploy, use `baobab app install` or `baobab app update`, never loose files. See `baobab-operations`.
