# Deployment and Operations

Baobab supports several working modes.

## 1. Full source mode

Use this when building the framework itself or contributing to core.

Typical audience:

- framework maintainers
- internal platform engineers
- deep custom integrators

## 2. Packaged server plus custom apps

Use this when a team wants a stable Baobab runtime and only develops or installs app modules.

Typical audience:

- local organization developers
- implementation partners
- internal app teams

## 3. Production runtime

Use packaged artifacts, installed apps, backups, and controlled restart flows.

## Backup strategy

Current recommended operational baseline:

- full database snapshot as one zip archive
- optionally include `.baobab/files`
- restore should bring database and files back together

## H2 and PostgreSQL

H2 is useful for development and local verification.
Production should be planned around PostgreSQL-shaped behavior.

## OpenAPI and diagnostics

Helpful runtime tools include:

- OpenAPI docs
- H2 console in development
- request logging
- actuator endpoints
- structured boot logs

