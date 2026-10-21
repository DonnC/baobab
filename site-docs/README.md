# Baobab engineering documentation

Start with the [public documentation](../docs/index.mdx) and [quickstart](../docs/start/quickstart.mdx).

This directory retains detailed engineering runbooks and dated test evidence. Earlier numbered guides describe historical behavior and are not alternative setup instructions.

Current operational references:

- [Compiled framework installation](docs/FRAMEWORK-ONLY-INSTALLATION.md)
- [Custom app management](docs/CUSTOM-APP-MANAGEMENT.md)
- [PostgreSQL upgrades and recovery](docs/DATA-SAFE-UPGRADES.md)
- [2026-10-18 verification record](docs/FRAMEWORK-ONLY-VERIFICATION-2026-10-18.md)
- [Current installer and CLI verification](docs/RELEASE-2026-10-20.md)

Core, Nginx prefix access and separate Task installation were confirmed on an Ubuntu 22.04 server on 21 October 2026. The [deployment record](docs/FRAMEWORK-ONLY-INSTALLATION.md#server-deployment-verified-by-the-operator) separates that installation from automated compatibility tests and workload benchmarks.

Release bundles include the matching operational runbooks under their own `docs/` directory. Follow the instructions shipped with your release when operating an existing installation.
