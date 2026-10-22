# Installation and updates

Use [Install Baobab](FRAMEWORK-ONLY-INSTALLATION.md) for a fresh Linux or WSL installation, starting with the received release files.

## Choose an operation

| Operation | Guide |
| --- | --- |
| Install core | [Fresh installation](FRAMEWORK-ONLY-INSTALLATION.md) |
| Install, back up or remove an app | [App management](CUSTOM-APP-MANAGEMENT.md) |
| Configure the reverse proxy | [Nginx](NGINX-PREFIX-DEPLOYMENT.md) |
| Update core, an app or its portal | [Guarded upgrades](DATA-SAFE-UPGRADES.md) |
| Update management tooling | [CLI update](FRAMEWORK-ONLY-INSTALLATION.md#update-the-cli) |

Core and custom apps are separate packages. Production hosts run compiled builds; source and frontend build tools stay in development.

## Update policy

Framework and app replacements require the publisher's supported transition contract, a matched backup and an isolated PostgreSQL rehearsal. Portal updates are shipped in the owning app package.

Follow required intermediate versions sequentially. The current contract permits additive changes and preserves existing data and constraints. Destructive/data-transforming migrations and existing-version H2 upgrades are not supported.

## Configuration

Runtime properties and managed secrets remain external to the JAR. Review property changes, then run `baobab restart`. Keep database settings consistent with the configuration used by backup and upgrade tooling.

Store matched backups off-host with restricted access. Recovery restores database, artifacts, configuration and files together into a new target.
