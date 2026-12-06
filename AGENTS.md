# Working on Baobab

Read [.agents/skills/baobab/SKILL.md](.agents/skills/baobab/SKILL.md) first. It explains the framework and which skill in [.agents/skills/](.agents/skills/README.md) covers each task.

Business rules belong in apps under `baobab-apps/`, not in the framework. See [CONTRIBUTING.md](CONTRIBUTING.md) before changing the framework.

## Shared framework conventions

- Search for existing constants and shared logic before adding literals or helpers. Reuse or extend their owning definition; create a new one only when absent or when the domain context differs. Job states and field keys live in `BaobabConstants.JOB_STATUS_*` and `BaobabConstants.JobFields`.
- Throw Baobab exceptions from framework and app-facing logic. Reuse the existing validation, configuration, permission, persistence and document exception families. For related execution failures, prefer one domain exception with a reason enum over a class for every minor case; preserve causes when wrapping third-party failures.
- Reuse `BaobabJsonUtils` for common JSON operations. Use the configured mapper and explicit shared serialization policies; do not construct or copy mappers in each feature. Shared utilities must also be usable by custom apps.
- Background jobs are generic framework infrastructure. Support app-defined logic, arguments, labels, result references, one-off and scheduled executions. Short/normal/long are presets; custom queue names and execution durations must be possible. Keep simple overloads and optional expert controls.

- Revamped document screens must retain an accessible default list/form view and a route back. Use the shared `/desk/documents/:documentType[/name]` route; retain normal permissions and core-authoring restrictions.

- Execution/evidence core documents are read-only in Desk and generic REST, including their default document views. Trusted server services can mutate them; supported developer submissions use JobManager or BaobabExceptionLogger. Do not introduce generic REST enqueue/log-write endpoints. Core configuration documents retain their intended administration flows.
- Background Job and Exception Log workspaces use manual refresh; no automatic polling. Active import progress polling is separate.
