# Baobab security status

Baobab is under active development. It is not yet certified for public deployment or hostile multi-tenant use. See [the assessment](docs/FRAMEWORK-REVIEW.md) for known release blockers, including completed browser authentication, file/document authorization and realtime subscription authorization.

The `local` profile trusts development actor headers, seeds demo identities and enables the H2 console. It binds to loopback but must not be exposed through a proxy, tunnel or public interface. Demo credentials are not suitable for real deployments. Default settings disable those development features; disabling them alone does not finish the security model.

Third-party Java apps and authored scripts are trusted executable code, not sandboxed plugins. Install only reviewed code. Keep real credentials and data out of examples, screenshots, logs and issue reports. Protect backups as sensitive data and test recovery before relying on them.

Report suspected vulnerabilities privately to the project maintainers rather than opening a public exploit issue. Use the repository's private security-reporting facility if enabled; otherwise contact a maintainer through their published contact channel. Provide an affected revision, minimal reproduction, impact and sanitized logs. No supported-version or response-time guarantee is established yet.
