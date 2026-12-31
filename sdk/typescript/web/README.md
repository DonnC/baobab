# @baobab/web

Everything a Baobab web frontend needs, with no framework dependency: a [browser client](#the-client) for the API, and Baobab's shared look: the design tokens, a few plain CSS components and a Tailwind theme that Desk and app portals use, so
everything an organisation runs on Baobab looks like one product.

| File | Use it for |
| --- | --- |
| `tokens.css` | Colours, type, radii, spacing and shadows as CSS variables. Import it first, everywhere. |
| `components.css` | `bb-btn`, `bb-input`, `bb-card`, `bb-badge`, `bb-table` and friends, for portals in any framework or none. |
| `tailwind-theme.css` | Tailwind CSS 4: `@import "@baobab/web/tailwind-theme.css";` after `tailwindcss` and the tokens. |
| `vant-flow.css` | Vant Flow forms in Baobab's colours, font and corners. Import after `tokens.css` wherever Vant forms render. |

Colours are RGB channels, so `rgb(var(--bb-brand) / 0.1)` and Tailwind's `bg-brand/10` both work.

Angular portals also have [components](../../../desk/projects/ui-angular/README.md): menus, dialogs, messages, badges and more.

## Theming

Override tokens after importing them. A rebrand or a tenant theme is one block, with no rebuild:

```css
@import "@baobab/web/tokens.css";
:root { --bb-brand: 37 99 235; --bb-brand-muted: 219 234 254; }
```

Keep colours in tokens. A component that hard-codes a colour stops following the theme.

## Use from a portal

In an app's portal, depend on the copy shipped with Baobab, as the Task app's operations portal does:

```json
"dependencies": { "@baobab/web": "file:../../../../sdk/typescript/web" }
```

## The client

The framework-owned, dependency-free browser transport package for Baobab portals. It has no Angular, React or Vue dependency and does not prescribe a UI. The JavaScript module and its TypeScript declarations are maintained here, **not copied into each app**.

```typescript
import { BaobabApi, BaobabUser } from '@baobab/web';

const api = new BaobabApi('default'); // same-origin Baobab hosting
const user: BaobabUser = await api.login(username, password);
const task = await api.getDocument<MyTask>('Task', reference);
const key = crypto.randomUUID();                              // once per thing being created
const task = await api.createDocument('Task', {subject: 'Call back'}, {idempotencyKey: key}); // retry with the same key
const progress = await api.getProgress('import:42'); // {state, done, total, percent, message} of your own long work
await api.saveDocument('Task', reference, {status: 'Done'});
const { items, unread } = await api.inbox({ unread: true }); // in-app notifications (experimental)
const { items: banners, count } = await api.banners();       // announcements to show at the top
const { items: popups } = await api.dialogs();               // pop-ups to show, one after another
await api.acknowledgeNotification(popups[0].name);           // or remindLater(name), markNotificationRead(name)
const summary = await api.request<MySummary>('/api/my-app/summary');
await api.logout();
```

`BaobabUser` includes the backend's extensible `metadata` map. Bearer credentials stay in private in-memory fields, never local/session storage. A portal Baobab serves on Desk's address passes `{ session: 'cookie' }` as the third argument: it signs in with Desk's HttpOnly session cookie, sends the CSRF token on changes, and `resume()` carries a session on after a reload. Requests carry the tenant header, reject traversed/arbitrary endpoint paths, preserve caller-supplied headers, and support multipart bodies without overriding their boundaries. `signInWithBaobab({ clientId, returnTo })` and `finishSignIn()` sign in on Baobab's own page with PKCE: sign-ins started in several tabs are kept apart, the browser returns to the page it started from, a scope without `api` reads the user from `/userinfo`, and `logout()` revokes the token. Business commands and any custom authentication provider remain backend/app responsibilities. This thin client does not bypass permissions or implement offline document storage.

### Development and updates

`baobab portal create APP NAME --prefix /path` configures a relative `file:` dependency on this package and Tailwind v4, installed in npm's linked-file mode; portal source imports the package name. Each portal keeps its own Angular/Tailwind dependencies and lockfile. The framework SDK is a shared workspace dependency, not part of an app's `node_modules` archive.

Change or fix shared transport here once. `baobab up` rebuilds every installed Angular portal whose source or this SDK changed. Rebuilding bundles is necessary: the deployed frontend contains a compiled snapshot, so a framework edit does not silently mutate already-deployed browser code. Preserve SDK compatibility; version the package and coordinate app migrations for breaking contract changes. Do not assume a local `file:` link is a published npm release—nothing is published automatically.

For an existing Angular portal, add this package as a `file:` dependency (as `portal create` does) and change the app's old relative client import to `@baobab/web`. New portals never generate a `baobab-api.ts` copy.

### Runtime hosting

After build, the package is bundled into each portal's compiled frontend. Baobab serves those assets at the installed app's registered URL prefix, on its Spring server, alongside the API. There is **no SDK Node server and no portal Angular process in deployment**. The optional `portal dev` process is an Angular hot-reload tool that proxies to an already-running backend; it is not the deployed portal.

Tests: `node --test index.test.cjs` in this folder (no business database), and `npm test` in each portal.
### Deployment mounts

When `baseUrl` is omitted, the SDK reads the framework's `baobab-base-path`
meta tag from the served portal entry point. A portal mounted through Nginx at
`/baobab/task-portal/` therefore calls `/baobab/api/...` automatically. Pass an
explicit `baseUrl` only when deliberately overriding that deployment default.
SDK changes still require rebuilding dependent portals; the SDK is shared source,
not JavaScript injected dynamically into arbitrary third-party bundles.
