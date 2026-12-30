# Working on Baobab

Read [.agents/skills/baobab/SKILL.md](.agents/skills/baobab/SKILL.md) first. It explains the framework and which skill in [.agents/skills/](.agents/skills/README.md) covers each task.

Business rules belong in apps under `baobab-apps/`, not in the framework. See [CONTRIBUTING.md](CONTRIBUTING.md) before changing the framework.

## Shared framework conventions

- Reuse first. Before adding code, a field, a screen, an endpoint or a mechanism, find what Baobab and vant-flow already offer and use or extend it: vant field types and properties (Select, MultiSelect, Code, Text Editor, `placeholder`, `depends_on`), shipped client scripts (`baobab/client-scripts/`), shipped records, the notification event and channel SPIs, background jobs, `BaobabJsonUtils`, existing guards. Do not build parallel logic in Desk Angular for what a document, form property or client script can do. Core shipped items are editable only in contributor mode. A new avenue needs a stated reason why the existing one cannot serve. (2026-12-11)
- A change is finished when everything that describes it is: the page in `docs/`, the skill in `.agents/skills/` (the docs
  site serves both over MCP) and `CHANGELOG.md`. Search them for statements the change makes untrue, not only for a place
  to add the new ones. `DocsCurrentTest` in `baobab-cli` finds commands and APIs no skill mentions. (2026-12-17)
- Baobab is open to app developers: whatever the framework or Desk can do, a custom app must be able to do through the
  same flow and rules. Ship each feature with its Java API in `baobab-core` (usually on `Baobab`) and REST, documented. (2026-12-15)
- Fetch what is needed, when it is needed. A screen asks for the fields, records and metadata it shows, at the moment it shows them; never full definitions, whole records or catalogues to show a name or a count. When the API cannot serve that narrowly, add a narrow server read rather than over-fetching in the browser. Treat everything sent to a browser as visible to its user (network tab, storage, page source): send nothing a person may not see, and keep secrets and other people's data on the server. Prefer one batched request over many, reuse caches and WebSocket hints for freshness, and keep full APIs unchanged for apps. (2026-12-22)
- Design for scale, not for the sample app. Before a change is done, ask how it behaves with 50+ installed apps, thousands of document types, documents with hundreds of fields or child rows, millions of records, hundreds of concurrent users, integrations calling the API in bulk, and large files. Cost must follow what a person sees or asks for, not what is installed: bound every list, batch per type instead of per record, page and stream large data, keep per-request work off the request path when it can be cached or precomputed, never load a whole table or file into memory, and cap inputs (ids, rows, sizes). State the limits a feature keeps, and test or measure the large case when it is the risk. (2026-12-22) Treat every deployment as already large: many servers, thousands of users, high traffic. Proven infrastructure for scale, such as Redis beside the database, is a first-class part of the framework, not an option for "big sites"; keep a working local development path. (2026-12-30)
- Search for existing constants and shared logic before adding literals or helpers. Reuse or extend their owning definition; create a new one only when absent or when the domain context differs. Job states and field keys live in `BaobabConstants.JOB_STATUS_*` and `BaobabConstants.JobFields`.
- Throw Baobab exceptions from framework and app-facing logic. Reuse the existing validation, configuration, permission, persistence and document exception families. For related execution failures, prefer one domain exception with a reason enum over a class for every minor case; preserve causes when wrapping third-party failures.
- Reuse `BaobabJsonUtils` for common JSON operations. Use the configured mapper and explicit shared serialization policies; do not construct or copy mappers in each feature. Shared utilities must also be usable by custom apps.
- Background jobs are generic framework infrastructure. Support app-defined logic, arguments, labels, result references, one-off and scheduled executions. Short/normal/long are presets; custom queue names and execution durations must be possible. Keep simple overloads and optional expert controls.

- Revamped document screens must retain an accessible default list/form view and a route back. Use the shared `/desk/documents/:documentType[/name]` route; retain normal permissions and core-authoring restrictions.

- Execution/evidence core documents are read-only in Desk and generic REST, including their default document views. Trusted server services can mutate them; supported developer submissions use JobManager or BaobabExceptionLogger. Do not introduce generic REST enqueue/log-write endpoints. Core configuration documents retain their intended administration flows.
- Background Job and Exception Log workspaces use manual refresh; no automatic polling. Active import progress polling is separate.

- Audit data is structured framework infrastructure; audit retention, archival and purging belong to custom apps/deployment policy using existing background jobs and trusted data APIs. Do not assume an industry or implement audit expiry defaults or a retention engine. Integrate existing document activity and Version history; preserve their ownership and server-side visibility checks.

- Audit and exception recording default to bounded fire-and-forget execution; explicit synchronous APIs remain available. Automatic audit events submit after commit, omit routine successful reads by default, and retain meaningful actor/target/outcome/correlation context. Never use caller-runs for evidence queues or a BackgroundJob per event. (2026-12-07)
- Document Activity contains Version field changes only: latest20 with a filtered Version-list continuation. Reuse WebSockets for identifier-only committed-change hints and authorize the single Version fetch; do not broadcast historical values. Read-only forms retain control appearance and server-enforced immutability. (2026-12-07)

- Authentication uses the universal `BaobabAuthenticationProvider` contract with explicit optional
  capabilities and Baobab failures for unsupported operations. Preserve login-only provider compatibility.
  Email is the primary normalized, tenant-unique User identifier; UUID is internal. Phone is optional and
  User extension maps remain available. API credentials are an optional capability of any User, without
  mandatory human/machine types. Sync/refetch use `BaobabIdentityManager` and framework jobs. (2026-12-07)

- Reuse Vant native form buttons (`formReady` / `frm.add_custom_button`) before adding parallel panels to
  standard document forms. Explicit server commands return false from their callback to suppress generic
  form Save; make immediate persistence clear while ordinary profile edits retain their Save workflow.
