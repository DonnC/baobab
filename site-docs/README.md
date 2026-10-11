# Baobab engineering documentation archive

The public docs.page source is now [../docs/](../docs/index.mdx), configured by
[../docs.json](../docs.json). Start with its [quick local setup](../docs/start/quickstart.mdx).

This folder preserves earlier architecture guides and, under `docs/`, the moved
operational runbooks and dated verification records. Some older numbered guides
contain superseded startup instructions; prefer the public quickstart for a new
workspace and the release-matched runbook for an existing packaged installation.
Release packaging reads operational guides from `site-docs/docs/` while retaining
the `docs/` layout inside transfer bundles.

Recommended reading order:

1. [00-introduction.md](./00-introduction.md)
2. [01-quickstart.md](./01-quickstart.md)
3. [02-core-architecture.md](./02-core-architecture.md)
4. [03-documents-and-metadata.md](./03-documents-and-metadata.md)
5. [04-persistence-and-magic-morph.md](./04-persistence-and-magic-morph.md)
6. [05-hooks.md](./05-hooks.md)
7. [06-relations-generated-models.md](./06-relations-generated-models.md)
8. [07-realtime-files-client-scripts.md](./07-realtime-files-client-scripts.md)
9. [08-desk-vant-client-api.md](./08-desk-vant-client-api.md)
10. [09-cli-reference.md](./09-cli-reference.md)
11. [10-apps-migrations-runtime-workspace.md](./10-apps-migrations-runtime-workspace.md)
12. [11-deployment-ops.md](./11-deployment-ops.md)
13. [12-performance-scalability.md](./12-performance-scalability.md)
14. [13-task-and-loan-examples.md](./13-task-and-loan-examples.md)
15. [14-security-permissions-and-frm-metadata.md](./14-security-permissions-and-frm-metadata.md)
16. [15-web-pages-external-clients-and-exception-log.md](./15-web-pages-external-clients-and-exception-log.md)
17. [16-external-persistence-and-app-dependencies.md](./16-external-persistence-and-app-dependencies.md)

Audience split:

- Product and technical leads: start with `00`, `02`, `12`
- Backend developers: start with `01`, `03`, `04`, `05`
- Frontend and desk developers: start with `08`, `14`
- Operators and DevOps: start with `09`, `10`, `11`, `15`
