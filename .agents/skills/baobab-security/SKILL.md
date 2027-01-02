---
name: baobab-security
description: Configure identity and access in Baobab. Use when plugging in sign-in or an identity provider, adding one-time codes, accepting external tokens, managing passwords, sessions, machine clients, roles and permissions, limiting records with BaobabRecordScope, hiding or masking fields with BaobabFieldPolicy, or working with tenants and sites.
---

# Baobab security

Baobab separates who you are from what you may do. A provider verifies credentials and returns one identity. Baobab issues a tenant-bound session and checks roles and permissions on each request.

There are four layers. Pick the right one:

| Question | Mechanism |
| --- | --- |
| Who is this? | Authentication provider, token authenticator, machine client |
| May they use this document? | Roles and `RolePermission` |
| Which records? | `BaobabRecordScope`; one record for one user or role: a record share |
| Which fields? | `BaobabFieldPolicy` |

Ownership and approval eligibility are app rules; put them in services or commands.

## The identity

`BaobabAuthenticatedUser(id, username, email, displayName, tenantId, roles, metadata)`. `id`, `username` and `tenantId` are required.

- Roles are trusted assertions from the provider and resolve to the tenant's `Role` documents. Unknown roles grant nothing.
- `metadata` reaches the browser. Never put passwords or upstream tokens in it.
- Providers must reject disabled users and verify tenant membership. A requested tenant is not proof, and Baobab rejects a returned tenant that differs from the requested one.

## Authentication providers

Baobab uses the first configured, in this order. With none, sign-in is refused; there is no built-in password.

**1. A custom bean in an app**

```java
@Bean
BaobabAuthenticationProvider authenticationProvider(MyIdentityApi api) {
    return request -> {
        var user = api.login(request.username(), request.password(), request.tenantId());
        if (!user.enabled()) throw new BadCredentialsException("Invalid credentials");
        return new BaobabAuthenticatedUser(user.id(), user.username(), user.email(),
                user.displayName(), user.tenantId(), user.roles(), user.metadata());
    };
}
```

`BaobabAuthenticationRequest` has `tenantId`, `username`, `password` and `factors`. Throw `BadCredentialsException` for rejection and `AuthenticationServiceException` when the provider is down (503).

**2. Built-in HTTP adapter**, for an API returning that identity JSON:

```yaml
baobab:
  security:
    authentication:
      api-url: https://identity.example.org/api/login
```

It POSTs `{"tenantId", "username", "password"}`. 200 is the identity, 401 or 403 reject, anything else is 503. HTTPS is required (`allow-loopback-http: true` for tests), redirects are not followed, and responses are capped at 64 KiB.

**3. Spring Security**: your `AuthenticationManager`, or a `UserDetailsService` with BCrypt. Limited to the tenant in `baobab.security.authentication.spring-tenant` (default `default`). Authorities map to role names without `ROLE_`.

**4. Local credentials**: `baobab.security.authentication.local.enabled: true`, BCrypt hashes in a private table. The installer sets this up.

## Second sign-in step

```java
return request -> {
    var user = api.login(request.username(), request.password());
    if (!otp.verify(user, request.factors().get("otp")))
        throw new BaobabSignInChallenge("otp", Map.of("sent_to", user.maskedPhone()));
    return toBaobabUser(user);
};
```

Login answers 401 with `{"detail", "code", "challenge": "otp", "details": {...}}`. The client resends with `"factors": {"otp": "246810"}`. Each attempt counts towards the limit. Never put secrets in `details`.

## External tokens

A bearer token that is not a Baobab session is offered to each `BaobabTokenAuthenticator` in bean order.

```java
@Bean
BaobabTokenAuthenticator identityServerTokens(JwtDecoder decoder) {
    return (token, tenant) -> {
        if (!token.contains(".")) return Optional.empty();   // Not ours: let the next one try
        Jwt jwt = decoder.decode(token);                     // Throws when invalid: the request gets 401
        return Optional.of(new BaobabAuthenticatedUser(jwt.getSubject(), jwt.getClaimAsString("email"),
                jwt.getClaimAsString("email"), jwt.getClaimAsString("name"), tenant,
                Set.copyOf(jwt.getClaimAsStringList("roles")), Map.of("source", "identity-server")));
    };
}
```

It runs on each request, so cache expensive checks.

## Sign-in API

```http
POST /api/auth/login
X-Baobab-Tenant: default
Content-Type: application/json

{"username": "alice@example.org", "password": "..."}
```

Returns `accessToken`, `tokenType: "Bearer"`, `expiresAt`, `user`. Send `Authorization: Bearer <token>` and the same tenant header afterwards. `GET /api/auth/me` returns the user; `POST /api/auth/logout` revokes.

Browsers also get a `baobab_session` cookie: `HttpOnly`, `SameSite=Lax`, `Secure` over HTTPS. A state-changing request with only the cookie must repeat the `XSRF-TOKEN` cookie in an `X-XSRF-TOKEN` header, else 403 `BB-21`. Angular does this by itself; `@baobab/web` sends a token instead.

## Confirming it is the person

Sensitive changes call `Baobab.requireConfirmed()`: it throws `BaobabConfirmationRequiredException` (`CONFIRM_FIRST`,
`BB-17`, 403) until the signed-in person has entered their password on Baobab's own page (`/desk-ui/confirm`, a full
page load with no form scripts, refused in a frame or an opened window). `POST /api/auth/confirm` `{"password"}` confirms;
`GET` returns `{"until"}`. The time lives in the server session only, for **System Settings → Confirmation lasts** (1 to
15 minutes, default 5), and is recorded as `identity.confirmed`. Desk's error handler and `frm.call` open the page on
`BB-17`; portals use `error.needsConfirmation` and `api.confirmIdentity()` from `@baobab/web`. Used by app on/off, site
key rotate/retire and directory settings apply/trust, which no longer take a password in the body. API keys and tokens
cannot confirm. Never ask for a password in `frm.prompt`: Desk refuses Password fields there.

## Sessions and limits

Spring Session keeps sessions in Redis (`RedisSessionConfiguration`, `RedisIndexedSessionRepository`, keys `<key-prefix>:session:*`, indexed by person, no CONFIG commands sent), or in the database when `baobab.redis.enabled=false`. Idle timeout `spring.session.timeout` (15m), longest life `baobab.security.sessions.max-lifetime` (12h). Disabling a user ends sessions on their next request; a new password ends the others at once. `baobab.security.login-rate-limit.*` has `account-attempts` (10), `address-attempts` (60) and `window-seconds` (60). Wrong passwords count per account and address (another address cannot lock the person out), with a cap of ten times `account-attempts` per account across addresses; wrong API secrets count per API key and address. The sign-in path is matched after decoding. Too many attempts return 429 with `Retry-After`. Servers must share the datasource and have synchronized clocks. A workspace's **System Settings → Security** can only tighten these: shorter idle and lifetime, longer shortest password (up to 72), fewer wrong passwords (at least 3); a looser value is refused on save with the server's limit. `Baobab.settings().security()` gives the values in force. **Maintenance** (Security tab) refuses CREATE/WRITE/DELETE/DESIGN for everyone but System Managers with `BaobabMaintenanceException` (423, `MAINTENANCE`); reads, `/api/auth/*` and trusted system work go on.

Sign-in limits (`LoginRateLimiter`) count on every server together through `Baobab.limits().attempts(...)` in Redis, never a database table: per account from each address, per account at 10×, per address, wrong client secrets per address, and password checks and verifications apart; subjects hashed. `baobab.security.login-rate-limit.*` sets them; a workspace may lower the account limit in System Settings. Heavy requests (assistant, MCP, imports, reports, queries) share `baobab.security.heavy-requests-per-minute` per person as a sliding window.

## Watching sign-ins and the security posture

Apps watch sign-ins with `@EventListener void on(BaobabSignInEvent event)`: outcomes `SUCCEEDED`, `FAILED` (with
`reason`), `LOCKED`, `SIGNED_OUT`, `SESSIONS_ENDED`; workspace, username, client address, user agent, method
(`password` or `api-secret`), time. Delivered off the request on one thread, at most 1,000 waiting (then dropped and
counted in `baobab.signin.events.dropped`); never secrets. Accepted API secrets are not published. A hook on every
document type is `@BaobabHook(resource = "*", event = AFTER_SAVE|AFTER_DELETE, mode = ASYNC)`; what it saves does not
call it again. `Baobab.securityPosture()` / `GET /api/system/security/posture` (main-workspace System Managers): password
minimum, sign-in limits, session lifetime, development sign-in, demo users, directory sign-in and LDAPS, site key
rotated at, System Manager and API secret counts. See `docs/build/security.mdx`.

## Other applications signing people in through Baobab

Baobab is an OpenID Connect provider (`baobab.security.sso.enabled=false` turns it off; set `baobab.security.sso.issuer` in production). An administrator adds a **Connected App** (exact return addresses, what it may see), and the application uses the standard code flow with PKCE against `/.well-known/openid-configuration`. Extra claims: a `BaobabSignInClaims` bean. Other pages: a `BaobabSignInPages` bean. **Connect** on its form, `GET /api/connected-apps/{name}/setup` and `Baobab.connectedApps().setup(name)` give the values, ready examples (Spring Boot, Node.js, Python with FastAPI and Authlib, a portal, plain values) and what is missing. The application keeps its own session; when it ends, it sends the person to `/oauth2/authorize` again, which passes straight through while their Baobab session lasts. Server applications refresh access tokens (1h) with refresh tokens (12h); `/userinfo` takes the access token and returns the ID token's claims for the allowed scopes; `/connect/logout` signs out of Baobab. Programs with no person use API credentials (`X-Baobab-Client-Id` / `X-Baobab-Client-Secret`, or Basic), not this. `Baobab.connectedApps()` also makes secrets and withdraws access. See `docs/build/single-sign-on.mdx`.

Service-to-service: a **Server** Connected App with **Acts As** (a User) and `api` or `api.read` in May Use gets tokens with `grant_type=client_credentials` at `/oauth2/token` (client id and secret, Basic or form). It may have no Return Address (service-only; nobody signs in through it). The access token (1 h, no refresh token; ask again) acts as that user on the API; app and user are rechecked on every call. `ConnectedApp.serviceUser()` reads it.

- `api.read` tokens only read: anything but GET, HEAD and OPTIONS answers 403 (`BaobabAuthenticatedUser.isReadOnlyToken()`).
- **Only These Documents** (`document_types` on Connected App): its tokens reach only those types, intersected with the user's rights, even for a System Manager (`BaobabSecuritySnapshot.limitedTo`, `BaobabAuthenticatedUser.connectedAppDocuments()`). Options from `GET /api/connected-apps/document-types`.
- Access tokens carry `aud` = [client id, `baobab-api`] (`baobab.security.sso.api-audience`); Baobab refuses tokens without its audience.
- **New secret** keeps the previous one working for `previous-secret-overlap` (24h).
- `endSignIns(name)` (REST `POST /api/connected-apps/{name}/sign-ins/end`, form button **End all sign-ins**) ends every sign-in and token of the app.
- A Server app's **Sign-out Notice Address** gets OpenID back-channel logout tokens (`logout_token`, signed, `sub`, no `sid`) when someone's sign-in to it ends; this needs the issuer to be set.
- Not offered: `acr`/`amr`, token exchange, introspection.
- `@baobab/web`: `signInWithBaobab({ returnTo })`, sign-ins keyed by state, `/userinfo` when the scope has no `api`, `logout()` revokes the token.

## Passwords

`BaobabCredentialManager` has `changePassword(tenantId, username, current, new)` and `setPassword(tenantId, username, new)`. Local credentials provide one; with none, the endpoints answer 501.

| Endpoint | Who | Body |
| --- | --- | --- |
| `POST /api/auth/password` | The user | `{"current_password", "new_password"}` |
| `PUT /api/auth/users/{email}/password` | Anyone who may edit `User` | `{"password"}` |
| `POST /api/auth/password/forgot` | Anyone; always 202 | `{"email"}` |
| `POST /api/auth/password/reset` | Holder of a reset link | `{"token", "password"}` |

Local passwords: at least `baobab.security.password.min-length` characters (default 12, minimum 8), at most 72 bytes, not containing the user name. A new password ends the user's other sessions.

Forgotten passwords (`PasswordResets`): only for accounts with a Baobab password and no directory link. The mandatory `baobab.user.password_reset` email carries a 30-minute link to Desk's `/desk-ui/reset-password`; links are `Baobab.ephemeral("auth.password-reset")` values (token hashes only; taken once, atomically; only the newest link per person works), links use `BAOBAB_PUBLIC_URL` (or a `localhost` server), and a reset ends all sessions. Both endpoints count towards the sign-in limits. The link is in the Notification record's data, readable by whoever may read Notification. `@baobab/web` has `forgotPassword(email)` and `resetPassword(token, password)`; `login(user, password, factors)` and `error.nextStep` handle a second sign-in step.

## Machine clients

An external system authenticates as a `User`. Set `client_auth_enabled`, `client_id` and `client_secret` (stored hashed) on the user.

```http
Authorization: Basic base64(client_id:client_secret)
```

```http
X-Baobab-Client-Id: billing-sync
X-Baobab-Client-Secret: ...
```

It runs with that user's roles. Give each integration its own user so access can be scoped and revoked. Browser code must never contain a client secret.

## Initial users

| User | Role | Notes |
| --- | --- | --- |
| `admin@baobab.local` | System Manager | Protected: cannot be deleted, renamed, disabled or demoted |
| `developer@baobab.local` | Developer | Ordinary and editable |

`developer-secret` exists only in fresh clones. Demo machine credentials (`baobab.security.seed-demo-users`) are refused outside `local` and `test` profiles.

## Roles and permissions

`Role` names a group; `RolePermission` grants. A user has a `primary_role` and may have more in `role_assignments`. Effective permissions are the **union**. Permissions only grant; nothing denies.

Request bodies: 64 KB before sign-in, 10 MB after (`baobab.security.max-*-request-bytes`), 413 beyond; text values up to a million characters. A channel's or the assistant's stored secret must be re-entered when its destination changes. SMTP follows the private-address rule. The assistant's SQL needs `baobab.ai.sql.*` (never H2) and one workspace. Files: only images, PDFs, plain text, CSV, audio and video open inline; HTML, SVG, XML, scripts and anything else download, with `nosniff` and a no-script policy. Desk's policy allows images only from this server. The assistant's `read_system_facts` lists roles other than System Manager and Developer that may write form scripts, web pages or templates (`roles_writing_code_others_run`). Create only adds (client `id`/`docstatus` ignored, an existing `name` is 409, `insert` refuses a stored id). Table-row types are reached only through their record (403 on `/api/document/<row type>`). The server sets `comment_by`; only the author edits a comment, and the author, a System Manager or a Developer deletes it. A new record takes only its own form's draft uploads. The assistant neither filters nor sorts by hidden fields (list or text filters) and drops hidden row-type fields; record and draft values go in a separate data message, scanned for planted instructions (`ai.suspicious`); audit events of record calls reference the record. File lists show only own, public, or files on readable record types. Database, logs, backups and staging are owner-only (POSIX permissions, or on Windows an access list for the account and SYSTEM: `BaobabFileAccess.ownerOnly/createOwnerOnly/othersCanRead/fixHint` in baobab-core, used for every secret file); development actor headers and the H2 console need `server.address=127.0.0.1`. Backups hold the database and site key together: store them like the key. Form-builder tables that name a row type are TABLE (rows moved and sealed on start). File publish is checked on every File save. Sign-in limits evict instead of refusing; bad secrets count per address; password checks, verifications and sign-in have separate counters; `/oauth2/token` limits wrong secrets. `forward-headers-strategy=framework` refused (use `native` + `server.tomcat.remoteip.internal-proxies`); development sign-in answers only on localhost; clients never set `docstatus`; NUL in text is 400; assistant links only to Desk; `baobab.security.heavy-requests-per-minute` (30) per person for assistant, MCP and import requests.

User write is not escalation: anyone except a System Manager or Developer gives only roles they hold, and changes, disables, deletes, sets passwords for or issues API credentials to only people whose roles they also hold (`UserService.requireCanManage`). Deleting a User removes their Baobab password, directory link and sessions. Directory linking by email skips the built-in administrator, System Managers and Developers, and removes the Baobab password of anyone it links.

| Action | Module | Document | Allows |
| --- | --- | --- | --- |
| `access` | Yes | Yes | It appears for the user |
| `read` | | Yes | Lists and records |
| `create`, `write`, `delete` | | Yes | Those operations. `write` and `delete` also grant `read` |
| `design` | Yes | Yes | Authoring in Desk |

- A role has one rule per module and per document; edit the existing rule rather than adding one.
- Designing a document does not grant its records.
- Any document action implies `access`. A module stays visible while any of its documents is granted.
- System Manager and Developer can author any document. Developer is granted every registered document at startup. Give business users their own roles.
- Changes apply to open sessions on their next request. Each server caches for `baobab.security.permission-cache-seconds` (default 30, `0` disables). After commit the `baobab.permissions-changed` site event drops every server's cached permissions (and User/Role/RolePermission records) at once; underneath, servers sharing a database sync through `baobab.security.permission-sync-seconds` (default 5): the counter is read before a cached permission is used, at most that often, never while idle. Bursts are coalesced site-wide (first message at once, then at most every 250 ms, the last after the final change); the counter UPDATE runs on a background thread, falling back to the request when the server is busy. Settings saves (`baobab.settings-changed`) and key rotation (`baobab.site-key-rotated`) also apply on every server at once.

Desk has a role permissions grid. In code: `Baobab.can`, `Baobab.requirePermission`, and `@PreAuthorize("hasPermission('Task', 'READ')")` for the type. For one record: `Baobab.can(record, "approve")`, `@PreAuthorize("hasPermission(#name, 'Task', 'WRITE')")` or `@BaobabCan(document = "Task", action = "approve", record = "#name")`, which apps may put on their own annotations. Those answer for that record (role, scopes, shares, relations); a missing or unreachable record is refused. `READ_RECORDS`/`WRITE_RECORDS` mean READ/WRITE there.

### Document actions

Code asks for a permission, never a role name. A decision such as approve, reject or dispatch is an action of its document, which roles hold like `write`:

```java
@BaobabMethod(permission = "approve")
public Map<String, Object> approve(PurchaseOrder order, Map<String, Object> args) { ... }
```

- The default is `write`. Give each decision its own lowercase action so administrators choose who holds it.
- Calling the method needs the action from a role, with the record in the caller's scope, or a relation the caller holds to that record that allows the action at its current stage. Others get 403.
- Roles hold actions in the rule's `actions` field, one per line. The Desk grid shows an Actions column for documents that declare any. Granting an action also grants `read`.
- Desk shows a record's Actions menu with only the actions the user holds. `GET /api/core/document/{document}/actions` lists them with `allowed`.
- System Manager and Developer hold every action (`*`).
- In other code, such as a save rule, a record scope or a controller, check with `Baobab.can(document, "approve")` or `Baobab.requirePermission(document, "approve")`. Declare such actions on the document's service with `@BaobabActions("void_head_office")`, or on any bean with `@BaobabActions(document = "StockVoid", value = "void_head_office")` when the document has no service, so they appear in the Desk grid and in role files. Calls from code to a `@BaobabMethod` are not checked.

Do not write `if (user.hasRole("Approver"))`. Role names are data that administrators rename and split. A check like that also cannot be granted to a second role.

### Roles shipped by apps

An app ships its roles in `src/main/resources/baobab/roles/<name>.role.json`:

```json
{
  "role_name": "Purchase Approver",
  "description": "Approves purchase orders",
  "permissions": [
    { "module": "purchasing" },
    { "document": "PurchaseOrder", "read": true, "actions": ["approve", "reject"] },
    { "document": "Supplier", "read": true }
  ]
}
```

- Every grant has `read`, `create`, `write`, `delete`, `design` (default false) and `actions`. A `module` entry grants access to that module.
- At startup the role is created in each tenant if missing, and so are its missing rules. Existing rules keep administrators' edits: the only change is that actions the app ships for the first time (a new version adds `dispatch`, say) are added once. An action an administrator took away is never given back. Each rule remembers what the app shipped in `shipped_actions`. Permission flags (`read`, `write`...) on existing rules are never changed.
- Unknown documents are skipped with a warning. An action that neither a `@BaobabMethod` nor `@BaobabActions` declares is kept but logged.
- Assign shipped roles to users in Desk; the app never assigns them.

## Record scopes

Which records a user reaches, such as one branch:

```java
@Component
class BranchScope implements BaobabRecordScope {

    @Override
    public List<FilterCriterion> conditions(String documentType) {
        if (!Set.of("LoanApplication", "Customer").contains(documentType) || Baobab.can(documentType, "DELETE"))
            return List.of();
        return List.of(new FilterCriterion("branch", SqlFilterOperator.IN,
                myBranches.of(Baobab.user().getUserEmail())));
    }
}
```

All scopes must hold. For "sent by or received by my branch", return one `FilterCriterion.anyOf(List.of(sentByMe), List.of(receivedByMe))`: all conditions in a group, any one group. Never return an empty group or a null value. They apply to lists and link pickers, so counts stay right, and to each single read, change and delete. Outside the scope answers 404; a save moving a record out is 403. `Baobab.get` applies them. Framework work and direct service calls are **not** scoped. The field must have its own column.

## Share one record

`POST /api/shares/{type}/{name}` with `recipientType` (`User` or `Role`), `recipient`, `access` (`Read` or `Edit`) and optional `expiresAt`. The caller's role needs the document's `share` action and its own access to the record.

- One file: `POST /api/shares/File/{fileId}`, Read only, by someone who reaches the file themselves (uploader or reader of its record). The recipient reads `/api/core/files/{fileId}/content` and nothing else; Shared with me opens the file. File reads go through `FileReadAccess`.
- Files from code (`.replacing()` replaces the same-named file on the record): `Baobab.files().store(name, Path|InputStream, BaobabFiles.Options.in("folder")[.attachTo(type, name)][.publicFile()][.contentType(t)])` returns `Stored(id, name, folder, size, contentType, url)`; same store, File record and checks as uploads (public needs File `publish`, attaching needs `Baobab.can(record, WRITE)`); folders need no setup; streamed. Keep app files out of `exports` (report cleanup). Read a folder with `Baobab.files().folder(path, BaobabFiles.Browse.first()[.search(t)][.sortedByName()][.page(n)])` → `Folder(path, folders, moreFolders, files, total, page, size)`, only files the caller may read; REST `GET /api/core/files/folder?path=&search=&sort=name&page=&size=` (size ≤ 200). It never returns the storage path or store.
- Read a stored file from Java: `try (BaobabFiles.Opened f = Baobab.files().open(fileId)) { f.content() }` (name, contentType, size); same check as Desk (`FileReadAccess`); unreadable or missing is `BaobabNotFoundException`. Download a remote file into the store: `Baobab.files().fetch(url, options)` or `fetch(BaobabFiles.Fetch.from(url)[.name(n)][.maxBytes(b)][.timeout(d)][.allowPrivateNetwork()], options)`; defaults: any size (limit only if `maxBytes` set), 1 minute to start answering (download itself untimed), http/https only, private-network addresses refused, redirects (max 5) re-checked, streamed to a temp file, then `store` with its checks. Guard your own outgoing URLs with `BaobabAddresses.requirePublic(uri)` / `isPrivate(address)`.
- File stores: a `BaobabFileStorageProvider` bean (`com.baobab.core.files`: `key`, `store`, `load`, `delete`); `baobab.files.storage-provider` picks the store for new uploads; each file keeps its store; content is deleted after its File record's delete commits.
- In Desk: the **Share** button on a record, and **Shared with me** in the sidebar. Build a screen of your own only when an app needs a different flow.
- From Java: `Baobab.sharing().share(record, RecordGrant.user(email).edit().until(end))`, as the signed-in user. When the app decides (an assignment, an approval step), wrap it in `Baobab.asSystem`. End it with `stopSharingWithUser` or `stopSharingWithRole`.
- Scopes stay boundaries for shares unless the scope overrides `shareable(documentType)` to return true. Do that only for "my own work" scopes, never for branch or school limits.
- An Edit share allows changing the record and attaching files to it. A share never allows create, delete, document methods or sharing again, and never opens linked records.
- In app code that changes a record, check `Baobab.can(record, "WRITE")`, not `Baobab.can("Task", "WRITE")`: the record may be shared to read only. For actions a share must not allow, check `Baobab.can(record, BaobabRecordAccess.DIRECT)` and the role's action.
- Comments and versions follow their source record. Do not write shares through the document API; `RecordShare` is read-only there.

### Relations: a part in one record

For "the reviewer of this request may endorse it", not a role. Declare in `src/main/resources/baobab/relations/<Document>.relations.json`:

```json
{ "document": "PurchaseRequest",
  "relations": { "reviewer": { "label": "Reviewer", "can": ["comment"], "at": { "review": ["comment", "endorse"], "final": [] } } } }
```

- `at` keys are a workflow state's name or kind (`draft`, `review`, `corrections`, `final`); the name wins; `can` applies otherwise and to documents without a workflow.
- Only the document's own actions. `read`, `write`, `create`, `delete`, `share`, `export`, `design`, `access` are refused at start; holders always read the record through its share. At most 20 relations, 50 actions each; names are lowercase letters, digits, `_`.
- Give from code: `Baobab.asSystem(() -> Baobab.sharing().share(record, RecordGrant.user(email).as("reviewer")))`; `moveRelation(record, who, from, to)`, `endRelation(record, who, relation)`, `myRelations(record)`. REST: `relation` on `POST /api/shares/{type}/{name}`. Undeclared names are refused.
- A relation is its own share row: plain stop-sharing leaves it, `endRelation` leaves the plain share. Desk's Share panel shows its label, without controls.
- Holders get the declared actions on that record only (methods, `Baobab.can`, `hasPermission`, `@BaobabCan`), never write or delete, and never on other records. App-given relations (`asSystem`) cross boundary scopes as framework shares do; person-given ones do not.
- Cost: one indexed read (recipient, type, record), only for documents that declare relations and only when no role holds the action.

### Mentions

- Comments mention people and records as `@[User:<id>|Label]` and `@[Task:<id>|TSK-1]` in `content`. Build them with `Mention.user(id, label)` and `Mention.of(record)`; show them outside Desk with `Mention.plain(text)`.
- Comment from code with `Baobab.mentions().comment(record, text)`, not `addComment`, when people should be told. For an app's own text field use `check(before, after)` before saving and `tell(record, before, after)` after.
- Only people who can open the record are told, and an author can mention only records they can open. Never work around this; share the record first.

## Field policies

Hide or mask on the server:

```java
@Component
class PayrollPrivacy implements BaobabFieldPolicy {

    @Override
    public void beforeResponse(String documentType, Map<String, Object> document) {
        if ("Employee".equals(documentType) && !Baobab.can("Employee", "DELETE")) {
            document.remove("salary");
            document.computeIfPresent("national_id",
                (field, id) -> "****" + id.toString().substring(id.toString().length() - 4));
        }
    }

    @Override
    public Set<String> protectedFields(String documentType) {
        return "Employee".equals(documentType) && !Baobab.can("Employee", "DELETE")
                ? Set.of("salary", "national_id") : Set.of();
    }
}
```

`beforeResponse` runs on records from the document API and link pickers. Lists refuse to filter or sort by a field `beforeResponse` removes or masks for the caller; if it hides a field only for some records, also return it from `hiddenFields(documentType)`. Values sent for `protectedFields` are ignored, so a masked value cannot overwrite the real one. Policies do not apply to `Baobab.asSystem`, jobs or system hooks.

**Not covered:** `Version` history, list filters on the protected field, raw SQL, and app endpoints that build their own responses. Restrict `Version` with permissions.

A form script that hides or masks a field only changes the screen; the browser still has the value.

## Secret fields

Form Password fields are Secret fields (`fieldtype: secret`): encrypted with AES-256-GCM under the site key, bound to tenant, type, record and field (`table.column` for table rows), never returned.

- Responses, rows, lists and pickers show `{"isSet": true}` or `null`. Lists refuse to filter or sort by them; Version records the change masked.
- Send `{"isSet": true}` to keep, `{"isSet": true, "ref": token}` to replace with a staged value, a plain string to replace (API), `null`/`""`/`{"isSet": false}` to clear. Encrypted values from clients are refused.
- `POST /api/secrets/stage` `{documentType, field, value}` returns `{ref}`: same user, type and field, 15 minutes, needs CREATE or WRITE.
- Server code reads a value with `BaobabSecrets.reveal(document, "field")`. Nothing else decrypts.
- Keys: the server creates owner-only `.baobab/keys/site.key` on first start; other `*.key` files there are older keys that still decrypt. Backups carry the folder and restore installs it (the replaced key is kept). `BAOBAB_SECRET_KEY` overrides and is deployment-managed (not backed up). Startup fails when a recorded key id is missing; it never creates a key for a database that already uses one. No key CLI commands.
- Rotation: `Baobab.service(BaobabKeyRotation.class)` (`status()`, `rotate()`, `retire()`), REST `GET /api/system/secret-keys`, `POST .../rotate` and `.../retire` with `{"password"}`, Desk **Users → Site key**; System Manager of the main workspace only. Rotate writes a new `site.key` (old kept as `<id>.key`; other servers reload within 30 s) and queues the long job **Encrypt secrets with the new site key**, which re-seals Secret columns, extra-data values, table-row secrets and sign-in signing keys in every workspace, then stops requiring unused key ids at start. Retire moves unused key files to `retired/`. Each step is audited (security) and notified to System Managers (`baobab.site_key`). With `BAOBAB_SECRET_KEY` the deployment supplies the new key; rotate only re-seals.
- Backups: `baobab backup --encrypt` or `BAOBAB_BACKUP_PASSPHRASE` encrypts every entry of the `.tar.zst` but the manifest, uploaded file names included (AES-256-GCM in 1 MiB parts, PBKDF2-HMAC-SHA256 600k), `.enc`; the manifest says so and restore asks for the passphrase. Lost or stolen keys: see `docs/build/security.mdx` (If the key is lost / may have been stolen).
- Making a field Secret encrypts existing plain values on the next start, including `__del_` copies (then emptied).

## Tenants and sites

| | Tenant | Site |
| --- | --- | --- |
| Is | Rows partitioned by `tenant_id` | A separate installation |
| Shares | Server, database, apps | Only the machine |
| Users and roles | Per tenant | Per site |
| Choose when | Divisions on one codebase | Different customers, strict isolation, separate upgrades |
| Crossing | Not possible through a header | REST with a machine client the other site issues |

The tenant comes from the session (chosen at sign-in, or `X-Baobab-Tenant` for API clients), and the server checks membership. A header selects context; it never grants access. Only `Baobab.sqlAcrossTenants` reads across, explicitly.

## App routes

Every route needs sign-in by default. Public: the login API, public Web Pages, public files, portal assets, health. To open a route for guests, see `baobab-portals`.

For sensitive workloads, also review audit retention, encrypted storage, key management and `SECURITY.md`.

## Activity evidence

Request audit uses resolved identities and server-generated X-Baobab-Audit-Id, independent of optional text
logging. Existing X-Baobab-Request-Id caller correlation is preserved separately and is not authentication.
Anonymous/failed attempts live in a reserved installation-security partition; AuditEvent.read_installation
is a separate declared action. Generic tenant headers never grant that access. Scoped document activity
checks source READ/scopes; Version values also need Version READ and are conservatively withheld when
value-dependent or unknown custom field policies apply. Static type/field-only policies may explicitly
override requiresFullRecord() to false and declare every hidden field in hiddenFields(type); history then
removes those fields rather than hiding every diff. Never opt out for record-value-dependent logic. Generic Version access retains its existing contract and must stay narrow.
Audit capture defaults to bounded async after commit. Routine successful reads are omitted (baobab.audit.capture-reads opts in); security actions, failures and meaningful writes remain. Capture failures preserve the response and surface safe, rate-limited errors/metrics; no durable delivery claim. Explicit AuditRecorder.recordSync joins the business transaction.

## Universal identity lifecycle

`BaobabAuthenticationProvider` keeps one abstract authenticate method plus optional register, findUser,
searchUsers, refetch, sync, beginVerification/verify and password methods. Declare supported Capability
values; default methods throw BaobabAuthenticationException(UNSUPPORTED_OPERATION). New provider failures
use this Baobab family/reason enum. Spring authentication exceptions remain compatible.
Apps inject core `BaobabIdentityManager`: provider(), register(request), findUser(email), searchUsers(search),
sync([JobOptions]) and refetch(email[,JobOptions]). Provider operations are trusted Java; authorize custom
HTTP entry points. Sync/refetch enforce User read/write, sync_users and record scopes; job execution restores
and rechecks a human submitter. Scheduled trusted code can use an explicit system tenant context.

Email remains the primary user-facing identifier, normalized and tenant-unique; UUID is internal. Phone is
optional. User.getData persists extension maps, including through internal caches. Provider additionalData
is stored under private provider_data; never automatically expose it in authenticated-user metadata.
Identity bindings are server-owned source/externalId to User UUID. Email links only a user an administrator added
with no directory link yet (first sign-in), keeping their roles; an email linked elsewhere is a conflict.
Generic client writes cannot forge identity bindings. Shared User auth keys/statuses live in BaobabUserFields.

Native AD: opt-in baobab.security.authentication.ad.enabled, ldaps URL (name or IP), base/search-base, read-only
bind-user/bind-password, source, tenant, optional certificate-name. Search then bind exact matched DN; objectGUID
identity, no directory writes, no per-user sign-in method. Unlinked accounts with a Baobab password fall back to it
when the directory refuses or is down (break-glass); linked people and ACCOUNT_BLOCKED never fall back. First sign-in always enrols.
Certificates: DirectoryTrust/DirectoryTrustManager/DirectorySocketFactory trust Java's CAs plus
.baobab/directory-trust.pem for directory connections only (never JVM-wide); the leaf must name the host or the
saved certificate-name. Desk Check connection (POST /api/authentication/ad-settings/check) shows name, issuer,
fingerprint, expiry before trust; /trust re-checks the fingerprint, asks the password, audits, saves the issuer
(from the chain or the directory's AIA entry via the lookup account). Refused binds map AD data codes 775/533/
532/773/701/530/531 to Reason.ACCOUNT_BLOCKED (403) with a plain message; lockouts are never copied to Users.
AD sync streams pages on one connection through an ordinary long framework job, commits each user, no
restartable LDAP cursor or per-user job; reruns idempotent. Scheduled identityJobs.synchronizeAll runs
"0 0 1 1,15 * *" and skips providers without SYNC. Leavers (linked, not listed) are disabled, never deleted,
marked disabled_by_directory and re-enabled only by the directory; a sync listing under half of >10 linked people
disables nobody. Only one sync per source/tenant; refetch is a normal job.

The assistant tool read_system_facts gives everyone the sign-in method, sync schedule and last result, job and
error counts, published workflows and apps; read as system, no secrets or record data; the directory address
only for manage_authentication.

Public register defaults off (baobab.security.registration.enabled and .tenant); never assign caller roles.
Verification API delegates to providers, which MUST bind and expire flows, enforce single use and attempts;
no built-in SMS/email transport. PASSWORDLESS_LOGIN is explicit and needs a portal supplying factors.
Desk User workspace reuses standard forms for editing, supports independent login/API access and one-time
credential generation/rotation/revocation. Same User/permissions for all uses; no human/machine type.
See docs/build/security.mdx for supported operations, configuration and limitations.

Credential UI: newly generated API credentials open a native modal showing/copying only the one-time secret. Shared UserApiCredentialsComponent supplies Generate/Rotate/Revoke commands; the workspace renders its controls and the standard Vant form registers native frm.add_custom_button handlers through formReady, with pending edits saved first. API key stays visible on the record, with no copy icon.
Keep raw client_secret hidden in standard User forms to avoid browser credential autofill into Client Label.
Client Label is an optional description, never assigned from the signed-in actor. Password setting and
registration require matching confirmation fields. User Activity reuses Version diffs; audit events stay
in the global audit workspace, and secret values remain masked.

Compact generated credentials: core BaobabApiKeys owns bbk_ +12 CSPRNG bytes (20 characters) and bbs_
+20 CSPRNG bytes (31 characters/160 random bits). Do not shorten by truncating UUIDs or passwords.
Existing API identifiers remain valid and secret rotation preserves them. Schema uniqueness is per tenant
and client_id; append migrations rather than editing applied changesets. Visible names are API key/API
secret; keep persisted/wire client_id/client_secret and existing headers compatible.

Credential generation/rotation/revocation are explicit immediate commands, not draft form edits. Their
confirmation text states immediate persistence; the one-time secret dialog acknowledges Saved, and revoke
shows saved-result feedback. Native form callbacks return false to avoid an unintended generic Save.

AD administration: settings live in private `.baobab/authentication-ad.properties`; a restart applies
them, or `POST /api/authentication/ad-settings/apply` (Desk: Apply now) after the caller confirmed it is them
(`Baobab.requireConfirmed()`; audit action security.authentication_settings.apply); the gateway then rebuilds
its provider and existing sessions stay. Deployment properties override the file. Optional Desk management
requires ad.settings-enabled, ad.settings-tenant and User manage_authentication. Secrets never return in
settings responses; blank preserves the password. Trust anchors stay operator-managed in the server JVM.
Native AD sessions set BaobabUserFields.LOCAL_AUTHORIZATION_USER_ID to the linked UUID, so local roles and
status remain authoritative after sign-in. Other providers retain trusted provider-role behavior by default.
