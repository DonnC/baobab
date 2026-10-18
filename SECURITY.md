# Baobab security status

Baobab is under active development. It is not yet certified for public deployment or hostile multi-tenant use. API-backed browser login, bounded login rate limiting and shared JDBC sessions are implemented; see [authentication configuration and limits](site-docs/docs/AUTHENTICATION.md). See [the assessment](site-docs/docs/FRAMEWORK-REVIEW.md) for remaining release blockers, including file/document authorization and realtime subscription authorization.

The `local` profile trusts development actor headers, enables demo machine credentials and the H2 console. It binds to loopback but must not be exposed through a proxy, tunnel or public interface. Demo credentials are not suitable for real deployments. Default settings disable those development conveniences; disabling them alone does not finish the security model.

Startup still ensures the built-in admin and editable example/test User records. No human password or production demo machine secret is seeded. The admin and System Manager role are protected by document lifecycle services; trusted hooks/adapters, direct persistence and database administrators can bypass those guards. External authentication providers must authorize administrative roles themselves; an admin-looking email is not sufficient. See [seed policy](site-docs/docs/AUTHENTICATION.md#seeded-system-and-example-users).

Third-party Java apps and authored scripts are trusted executable code, not sandboxed plugins. Install only reviewed code. Keep real credentials and data out of examples, screenshots, logs and issue reports. Protect backups as sensitive data and test recovery before relying on them.

Report suspected vulnerabilities privately to the project maintainers rather than opening a public exploit issue. Use the repository's private security-reporting facility if enabled; otherwise contact a maintainer through their published contact channel. Provide an affected revision, minimal reproduction, impact and sanitized logs. No supported-version or response-time guarantee is established yet.
