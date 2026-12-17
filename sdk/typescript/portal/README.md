# @baobab/portal-sdk

The framework-owned, dependency-free browser transport package for Baobab portals. It has no Angular, React or Vue dependency and does not prescribe a UI. The JavaScript module and its TypeScript declarations are maintained here, **not copied into each app**.

```typescript
import { BaobabApi, BaobabUser } from '@baobab/portal-sdk';

const api = new BaobabApi('default'); // same-origin Baobab hosting
const user: BaobabUser = await api.login(username, password);
const task = await api.getDocument<MyTask>('Task', reference);
await api.saveDocument('Task', reference, {status: 'Done'});
const { items, unread } = await api.inbox({ unread: true }); // in-app notifications (experimental)
const summary = await api.request<MySummary>('/api/my-app/summary');
await api.logout();
```

`BaobabUser` includes the backend's extensible `metadata` map. Bearer credentials stay in private in-memory fields, never local/session storage. Requests carry the tenant header, reject traversed/arbitrary endpoint paths, preserve caller-supplied headers, and support multipart bodies without overriding their boundaries. Business commands and any custom authentication provider remain backend/app responsibilities. This thin client does not bypass permissions or implement offline document storage.

## Development and updates

`baobab portal create <app> <portal> /<suffix>` configures a relative `file:` dependency on this package and Tailwind v4. `portal install` explicitly uses npm's linked-file mode; portal source imports the package name. Each portal keeps its own Angular/Tailwind dependencies and lockfile. The framework SDK is a shared workspace dependency, not part of an app's `node_modules` archive.

Change or fix shared transport here once. `baobab test run` builds every enabled installed Angular portal and runs shared SDK, frontend, CLI and backend checks. Rebuilding bundles is necessary: the deployed frontend contains a compiled snapshot, so a framework edit does not silently mutate already-deployed browser code. Preserve SDK compatibility; version the package and coordinate app migrations for breaking contract changes. Do not assume a local `file:` link is a published npm release—nothing is published automatically.

For an existing Angular portal:

```powershell
baobab portal configure --app task --name operations
baobab portal install --app task --name operations --update-lock
baobab portal sdk-test
baobab portal build --app task --name operations
```

Change the app's old relative client import to `@baobab/portal-sdk` once during migration. `portal configure` preserves app source, scripts, other dependencies and PostCSS plugins; it does not delete a developer's existing client files. New portals never generate a `baobab-api.ts` copy. The Task example has already been migrated and its redundant copy removed.

## Runtime hosting

After build, the package is bundled into each portal's compiled frontend. Baobab serves those assets at the installed app's registered URL prefix, on its Spring server, alongside the API. There is **no SDK Node server and no portal Angular process in deployment**. The optional `portal dev` process is an Angular hot-reload tool that proxies to an already-running backend; it is not the deployed portal.

Tests: `baobab portal sdk-test` (no business database), `baobab test run`, and the Task example's isolated `portal e2e --app task --name operations` workflow.
# Deployment mounts

When `baseUrl` is omitted, the SDK reads the framework's `baobab-base-path`
meta tag from the served portal entry point. A portal mounted through Nginx at
`/baobab/task-portal/` therefore calls `/baobab/api/...` automatically. Pass an
explicit `baseUrl` only when deliberately overriding that deployment default.
SDK changes still require rebuilding dependent portals; the SDK is shared source,
not JavaScript injected dynamically into arbitrary third-party bundles.
