# Baobab authentication

Baobab separates identity verification from document authorization. Supply a trusted provider; Baobab consumes a uniform identity, issues a tenant-bound session and checks framework permissions. No local User mirror is required. Existing machine-client authentication remains separate.

## Identity contract

`BaobabAuthenticatedUser` lives in core:

```json
{
  "id": "external-123", "username": "alice", "email": "alice@example.org",
  "displayName": "Alice", "tenantId": "tenant-alpha", "roles": ["Developer"],
  "metadata": {"department": "Operations", "costCentre": "OPS-01"}
}
```

ID, username and tenant are mandatory. Missing roles/metadata become empty collections; display name falls back to username. Metadata is public client-visible application data, never passwords or upstream tokens. Use stable IDs and JSON-compatible values. Collections are copied; treat nested metadata as immutable.

Providers must reject disabled users and verify tenant membership. A requested tenant is not proof of membership. Baobab rejects a returned tenant mismatch. Roles are trusted provider assertions, never client-provided claims. Known role names resolve tenant-local Role Permission definitions; unknown roles grant no access. `System Manager` deliberately grants full framework access: assert it carefully.

## Custom provider

In an installed app's scanned Spring package:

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

The framework default backs off. The API/client/mapping is yours. Throw Spring `BadCredentialsException` for rejected credentials, `AuthenticationServiceException` for an unavailable provider. Unexpected runtime failures also fail closed with 503. The auth path does not expose/log upstream bodies or credential-bearing exception messages.

## Built in HTTP adapter

For an API returning the exact identity JSON:

```yaml
baobab:
  security:
    authentication:
      api-url: https://identity.example.org/api/login
```

Baobab POSTs `{ "tenantId": "...", "username": "...", "password": "..." }`. Email may be the username. HTTP 200 returns identity; 401/403 reject credentials; other errors return 503. Timeouts: 5-second connect, 10-second request. Responses are limited to 64 KiB; redirects are disabled. HTTPS is required. `allow-loopback-http: true` permits HTTP only on loopback for tests. The endpoint is administrator-configured, never caller-controlled. Use your own provider for API keys, different payloads, MFA or arbitrary response mapping.

## Spring Security default

Without a custom provider/API URL, Baobab delegates to your `AuthenticationManager`, or `UserDetailsService` with BCrypt. After those, an explicitly enabled built-in local credential store is supported (`baobab.security.authentication.local.enabled=true`). There is no generated/hard-coded human password; with neither a supplied store nor configured local credentials, login is denied.

Local credentials live in the private tenant-keyed `baobab_auth_credentials` table, not User document fields or public metadata. The deployment wizard supplies a hash-only bootstrap file via `baobab.security.authentication.local.bootstrap-file`: `{"admin":"<BCrypt hash>","test":"<BCrypt hash>"}`. Both hashes must use cost 10–14. Startup after identity seeding initializes missing default-tenant credentials transactionally and deletes the bootstrap file after commit; restart never overwrites existing passwords. Login checks the current User's enabled/Active status and roles and returns the same universal identity with `metadata.source=local`. Passwords exceeding BCrypt's 72-byte limit are rejected. Custom providers, configured remote API and supplied Spring authentication retain precedence. See [framework installation](FRAMEWORK-ONLY-INSTALLATION.md) and [guarded update boundaries](DATA-SAFE-UPGRADES.md) for configuration and current credential-administration limitations.

Exception for onboarding: with a local/test/load-test profile and `seed-demo-users=true`, an otherwise unconfigured provider accepts the seeded example account `developer@baobab.local` with its current `developer-client` machine secret (`developer-secret` for a newly seeded account). It verifies the stored BCrypt credential and enabled status, rather than installing a separate human password. This fallback never applies in production and never gives admin a default password. A configured provider or Spring store takes precedence.

Standard Spring principals are restricted to `baobab.security.authentication.spring-tenant` (default `default`). Authorities map to role names with optional leading `ROLE_` removed. A global user store cannot implicitly grant every tenant. For multiple tenants/richer metadata, return `BaobabAuthenticatedUser` as the Spring principal or supply a custom provider. Managers receive `tenantId` in authentication details and must verify membership.

## REST API

```http
POST /api/auth/login
X-Baobab-Tenant: tenant-alpha
Content-Type: application/json

{"username":"alice@example.org","password":"password"}
```

`email` aliases `username`. Password whitespace is preserved. Response: `accessToken`, `tokenType: "Bearer"`, `expiresAt`, `user`. Send `Authorization: Bearer <token>` and the same tenant header on later calls. `GET /api/auth/me` returns the uniform user; `POST /api/auth/logout` revokes the token. Invalid/expired/revoked tokens and tenant mismatch get 401; authenticated users without permissions get 403.

Login is anonymous even in trusted local development and with a servlet context path. The default request logger omits all bodies, including app payloads that may contain credentials; it retains method, path, request ID, status and timing. DTO diagnostics are redacted, and malformed JSON never echoes credential-bearing parser diagnostics. Passwords/tokens are not stored in Spring authentication credentials. Login/me responses use `Cache-Control: no-store`.

## Seeded system and example users

Startup always creates missing `admin@baobab.local` and `developer@baobab.local` User documents in the default tenant. The second account is the editable example/test user; its historic email is retained for CLI/desk compatibility. Local/test/load-test demo profiles also seed `tenant-alpha`. This is bootstrap of the built-in tenants, not automatic provisioning of every future tenant.

The admin keeps its canonical email/name, active/enabled status and System Manager primary role. UserService rejects deletion, renaming, disabling, locking and demotion through the document lifecycle, including the generic API. RoleService protects System Manager from deletion/renaming. Admin profile fields and machine credentials can still be managed. Existing example-user profile, enabled status, primary role and credentials are not overwritten on restart; if its canonical document is deleted, the next startup recreates a missing example account. Existing role-permission rows are retained rather than reset.

`baobab.security.seed-demo-users` controls **demo machine credentials**, not whether those two identity records exist. It defaults to false; true requires a local/test/load-test profile. Only newly created example accounts in those profiles get `developer-client` / `developer-secret`. Production has no known seeded machine secret or default human password. Configure your authentication provider/Spring store or initialize local credentials before logging in. Do not automatically grant System Manager merely because an external provider returns an admin-looking email: it must authenticate and authorize that role itself.

These guards protect the supported lifecycle, not trusted app code using raw persistence, custom adapters/hooks, database administrators or direct SQL. An external identity provider still controls identity enablement, MFA and credential recovery. The framework superadmin is tenant-scoped, not an authorization bypass into every tenant or external identity store. Local setup installs Task as an ordinary removable example app, not a protected core module.

## Deployment limits

The default bounded process-memory store retains SHA-256 token digests, not raw tokens. Tokens contain 256 random bits. Defaults: 15-minute TTL, 10,000 sessions; configure `baobab.security.sessions.ttl-seconds` and `capacity`. Expired entries are reclaimed; full capacity fails closed. Restart revokes all sessions. Upstream identity/role changes are not reflected immediately; re-login/expiry/revocation is needed.

For replicas, use the built-in JDBC store:

```yaml
baobab:
  security:
    sessions:
      storage: jdbc
      ttl-seconds: 900
      capacity: 10000
    login-rate-limit:
      storage: jdbc
      account-attempts: 10
      address-attempts: 60
      window-seconds: 60
```

All nodes must use the same datasource, settings and synchronized clocks. Authentication infrastructure tables are created at startup; the database principal needs schema privileges. JDBC stores only token hashes and the public identity JSON, preserves sessions across node restarts and makes logout visible across nodes without a local cache. Issuance and rate-limit updates use separate database row locks to enforce global limits. This deliberately trades login write contention for predictable correctness; measure it under your workload. Database failures return 503 and never fall back to permissive memory storage. An application can still supply a `BaobabSessionStore` override; use `@Primary` when discovered dynamically.

Login attempts are bounded by tenant/account and remote IP in fixed windows. The IP check runs before parsing the login body; account names are normalized for throttling, not credential verification. Rejection returns 429, `Retry-After` and `Cache-Control: no-store`. The memory implementation bounds key count and fails closed under key pressure; JDBC shares counters across nodes. Rate storage defaults to session storage. Spoofed `X-Forwarded-For` headers are not trusted; configure a trusted proxy boundary explicitly before deploying behind a proxy. These limits are not MFA, bot protection or a complete account-abuse policy.

## Browser login

The Angular login form calls `/api/auth/login`, includes the selected tenant and handles invalid credentials, unavailable authentication and throttling. Desk routes require a live session. Same-origin API calls carry the Bearer token; external URLs never receive it. Logout revokes the server token, clears local identity and returns to login. Failed revocation still clears the browser and reports that server revocation was not confirmed.

Tokens and identities are held in memory, not local/session storage. Reloading requires sign-in again; this is intentional, not a persistent-cookie or refresh-token implementation. Stored legacy actor/token values are discarded. Expiry and API 401 responses clear authentication; tenant changes invalidate the token. Browser WebSocket notifications are disabled for Bearer sessions until the separate STOMP authentication boundary is implemented; REST login does not authorize a socket by impersonating a trusted actor.

This remains an extension boundary, not complete production IAM. Add TLS, your MFA/reset/SSO policy and audited proxy configuration; keep trusted actors off. File/WebSocket authorization and broader release gates still require review. A two-node disposable PostgreSQL verification is run automatically by `test load --database postgres`; that is functional evidence, not capacity or security certification.

## Browser test command

From `baobab-client`, run `npm test -- --watch=false --include=src/app/core/auth/browser-auth.spec.ts --include=src/app/features/auth/login.component.spec.ts`. Karma uses ChromeHeadless; install Chrome or set `CHROME_BIN` to a compatible Chromium binary. Seven browser assertions cover HTTP login/logout, storage rejection, external credential isolation, failed revocation and the rendered form's throttling/duplicate-submit/password behavior.

Verified on Windows on 3 October 2026: seven tests passed and the command exited 0 using Chrome headless shell 154.0.8037.92. A portable binary from [Chrome for Testing](https://googlechromelabs.github.io/chrome-for-testing/) was placed in ignored `.tools/chrome-for-testing/154.0.8037.92/`; no system browser was installed or changed. PowerShell example from `baobab-client`:

```powershell
$env:CHROME_BIN = (Resolve-Path '../.tools/chrome-for-testing/154.0.8037.92/chrome-headless-shell-win64/chrome-headless-shell.exe').Path
npm test -- --watch=false --include=src/app/core/auth/browser-auth.spec.ts --include=src/app/features/auth/login.component.spec.ts
```

Earlier Edge 154 attempts passed assertions but its launcher exited early and hung during cleanup; those were stopped and are not clean test-command passes. The portable Chrome run resolves that local runner limitation. These are browser component/service tests with mocked HTTP; the separate PostgreSQL probe exercises live HTTP across nodes. A full browser-to-live-server E2E run and remote CI execution are not claimed.
