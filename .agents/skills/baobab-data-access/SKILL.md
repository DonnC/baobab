---
name: baobab-data-access
description: Read and write Baobab data. Use when calling the document REST API, uploading files, using the Baobab static API, BaobabDB, FilterCriterion, Fetch or raw SQL, choosing between the document API and SQL, handling edit conflicts, or building reports and dashboards.
---

# Baobab data access

Choose the path by the guarantees you need.

| Path | Use for | Hooks, validation, history | Permissions |
| --- | --- | --- | --- |
| REST document API | Desk, external CRUD clients | Yes | Checked |
| `Baobab.get`, `Baobab.can` | Code acting for the user | Reads | Checked |
| Document service | Internal commands, every write from code | Yes | **Not checked** |
| `BaobabDB` | Controlled lower-level work | **No** | **Not checked** |
| `Baobab.sql` | Reports, joins, aggregates | Read-only | **Not checked** |

Raw SQL is faster because it skips work. Compare guarantees as well as time.

## Another app's documents

To start a record from another one, pass `Baobab.copyValues(record)` to `Baobab.create(type, values)`.

When an app works with documents it does not own, use the generic facade instead of depending on that app's classes: `Baobab.get(type, nameOrId)`, `Baobab.list(type, Map.of("field", value), limit)` and `Baobab.create(type, values)`. They act as the current user (READ, READ with record scopes, CREATE), and create runs the document's own service and hooks. Read fields with `document.fieldValue("field")`, which works whether or not the type has a generated class. Check `Baobab.meta().find(type)` first when the other app may not be installed.

## REST API

Root: `/api/document`, with the deployment prefix before it (`/baobab/api/document` by default on a server). `/api/resource` is a compatibility alias.

| Request | Permission | Result |
| --- | --- | --- |
| `GET /api/document/{document}` | READ | List |
| `GET /api/document/{document}/{name}` | READ | Record or 404 |
| `POST /api/document/{document}` | CREATE | Insert, 201 |
| `PUT /api/document/{document}/{name}` | WRITE | Save |
| `DELETE /api/document/{document}/{name}` | DELETE | Delete, 204 |
| `POST /api/document/{document}/{name}/method/{method}` | WRITE | Call a `@BaobabMethod` |

The key is the record's `name`, which is not always its UUID.

```bash
BASE=http://127.0.0.1:8080
AUTH="-u developer-client:developer-secret -H X-Baobab-Tenant:default"

curl $AUTH -H "Content-Type: application/json" \
  -d '{"subject": "Prepare onboarding pack", "status": "Open", "priority": "Medium"}' \
  $BASE/api/document/Task
curl $AUTH "$BASE/api/document/Task?limit=20&offset=0&status=Open"
curl $AUTH -G "$BASE/api/document/Task" --data-urlencode 'filters=[["due_date","<","2026-12-31"],["priority","in",["High","Urgent"]]]' \
  --data-urlencode order_by=due_date
curl $AUTH $BASE/api/document/Task/TSK-2026-00001
curl $AUTH -X PUT -H "Content-Type: application/json" \
  -d '{"status": "Done"}' $BASE/api/document/Task/TSK-2026-00001
curl $AUTH -X DELETE $BASE/api/document/Task/TSK-2026-00001
```

### Listing

- `limit` defaults to 20 and is capped at 1000; page with `offset`, or for long lists with the cursor: a full page has `X-Next-Cursor`, sent back as `after=` (no offset; refused with 400 under another order). The order always ends with last change, then id; empty values sort last.
- The `X-Total-Count` response header gives the number of matching records across every page, within the caller's record scopes. It stops at 1,000; when more match it reads `1000` and `X-Total-Count-More: true` is sent. `count=false` skips it. Java: `DocumentService.countUpTo(type, filters, cap)`; `count` stays exact. Virtual documents whose storage cannot count leave it out.
- `filters` is a JSON list of `[field, operator, value]`. Operators: `=`, `!=`, `>`, `>=`, `<`, `<=`, `like` (ignores case; `%` matches anything), `in` (a list), and `is` with `"set"` or `"not set"`. `!=` also matches records where the field is empty. On a tree type, `descendant of` and `descendant of or self` take a record's name or id and match everything under it (`SqlFilterOperator.DESCENDANT_OF`, usable in record scopes too); on a Link to a tree type they match records linked to anything under it (`["branch", "descendant of or self", "Northern Region"]`).
- Filter values can be `@me` (the caller, in links to User and in `owner`, `created_by`, `modified_by`), `@today`, `@today+7` and `@today-30`.
- Any other query parameter is an equality filter on that field.
- `search=text` finds records whose name, naming field (its value can change after the name is set), JSON-stored name fields (Data labelled Display Name, Full Name, Name or Title) or title-like or listed Data/Text fields contain it, four in all (the indexed columns, `BaobabSearchFields.of(definition)`), plus listed dropdowns whose option wording contains it; other JSON-stored fields only via `search_in`; `search_in=name,subject` picks the fields. Add `count=false` when the total is not shown: counting costs as much as the search.
- `order_by=field` with `order=asc|desc` sorts; ties and the default are the most recently changed first.
- Fields are the document's own plus `name`, `owner`, `created_by`, `modified_by`, `created_at`, `modified_at` and `docstatus`. Values must suit the field's type (dates as `2026-12-31`, links as the target's id). Anything else is a 400 with the reason, never a database error.
- A field a field policy hides from the caller cannot be filtered or sorted by.
- Child-table fields and paths into linked documents are refused here; use a command endpoint or a report query for those.
- A list is not an ownership policy. Use a record scope.

### Server-owned fields

`tenant_id`, `owner`, `created_by`, `created_at`, `modified_by`, `modified_at` and `version` cannot be set from a request. On `PUT`, `id` and `name` in the body are ignored.

### Edit conflicts

Send back the `version` you loaded. A newer save answers `409 Conflict` (`BB-32`) and nothing changes; reload and retry. Without `version` the save overwrites.

```bash
curl $AUTH -X PUT -H "Content-Type: application/json" \
  -d '{"status": "Done", "version": 3}' $BASE/api/document/Task/TSK-2026-00001
```

### Errors

The body is Spring's `ProblemDetail` (`application/problem+json`): `title`, `status`, `detail` (the text to show), `instance`, plus Baobab's `code`, `reference` (finds the log entry) and `timestamp`. Act on `code`. Status 401 means not signed in, 403 no permission, 404 not found or out of scope, 409 conflict, 429 too many sign-ins, 503 identity or database unavailable. Codes look like `BB-11`, `BB-30`, `BB-31`, `BB-32`.

### Form metadata

`/api/core/document/{document}/schema`, `/options`, `/authoring`, `/client-script` and `/form-runtime`. A schema describes a document type, not a record.
`GET /api/core/document[?module=app]` lists the types you may see without fields (menus, pickers); `GET /api/core/document/{document}/titles?ids=` names up to 100 linked records you may read. Use these instead of full schemas or records when only a name is shown.

Other routes: `GET /api/system/status` (includes `version`, the framework version; Desk's About panel at the foot of the sidebar shows it with the apps from `GET /api/system/apps`), `GET /api/system/apps`.

## Files

```bash
curl $AUTH -F "file=@spec.pdf" -F "documentType=Task" -F "documentId=<record id>" \
  $BASE/api/core/files/upload
```

Files are private unless `isPrivate=false`, which needs the `publish` action on File (`FileService.PUBLISH`). Unsaved-form uploads are capped per person (100) and removed after a day; names up to 200 characters, folders `[A-Za-z0-9 _./-]`.

| Route | Returns |
| --- | --- |
| `GET /api/core/files/{fileId}` | Metadata |
| `GET /api/core/files/{fileId}/content`, `/download` | Bytes |
| `GET /files/public/{tenantId}/{fileId}/{fileName}` | A public file, no sign-in |

A private file is readable by whoever may read its record, within their scope; an unattached one only by its uploader. Others get 404. Uploading needs create or edit rights on the document type. The default size limit is 20 MB (`spring.servlet.multipart.max-file-size`).

From code: `document.attachFile(fileName, fileUrl, isPrivate)`.

## The Baobab class

`com.baobab.core.Baobab`, static helpers for app code:

```java
Optional<BaobabDocument> task = Baobab.get("Task", name);   // As the user: 403 if they cannot read; applies scopes
boolean allowed = Baobab.can("Invoice", "WRITE");
Baobab.requirePermission("Invoice", "DELETE");              // 403 unless permitted

Baobab.service(Task.class);     // The typed service
Baobab.db();                    // BaobabDB
Baobab.meta();                  // Metadata registry
Baobab.user();                  // Current user: getUserEmail(), getUserName(), getRoles()
Baobab.tenant();                // Current tenant id
Baobab.realtime();              // RealtimeService
Baobab.cache(); Baobab.hooks(); Baobab.metrics(); Baobab.registry();
Baobab.cache("billing.rates").get(key, Rates.class, Duration.ofMinutes(10), this::fetch); // Shared by every server (Redis)
Baobab.locks().withLock("task.totals." + id, Duration.ofSeconds(30), () -> recalc(id));    // Across servers, with a lease
Baobab.siteEvents().publish("billing.rates-changed", Map.of("pair", pair));                // Every server hears it at once
Baobab.limits().rate("billing.quote", 100, Duration.ofMinutes(1)).require(customerId);      // 429 BB-19 across servers
Baobab.idempotent("billing.charge", Duration.ofHours(24)).run(paymentId, Charge.class, () -> charge()); // once per key
Baobab.counters().named("billing.quotes").add(customerId);                                   // atomic, every server
Baobab.counters().recordChanges("Loan");                                                     // moves on per committed change

Baobab.asSystem(() -> projectService.save(project));        // Trusted work in this tenant
Baobab.tree("Account").children("Assets", 50, 0);           // Tree types, as the user: roots, descendants, ancestors, paths, rebuild
Baobab.db().lockUntilCommit("org-holder:" + unit + ":" + duty);  // read-then-write rules take turns until commit (PG advisory xact lock; H2 no-op)
Baobab.db().countBy(definition, filters, "unit");            // count per value of a stored field, one GROUP BY, max 1,000 groups, no permission checks
// Extra tree-view columns (People per unit, totals): a BaobabTreeColumn bean, values for up to 200 readable ids per call
// listDocumentType()/listField() on the column make each value open that list filtered to the row.
```

Prefer constructor injection in services; use these where injection does not fit.

`asSystem` passes every permission check, record scope and field policy. Use it narrowly, after validating input.

## Read the smallest thing

| Need | Use |
| --- | --- |
| One field | `baobabDB.getValue(definition, name, "status", String.class)` |
| Existence | `baobabDB.exists(definition, name)` |
| A count | `baobabDB.count(definition, filters)` |
| A hydrated record | `service.getDocument(...)`, which uses the cache |
| A list | `service.getList(documentType, filters, limit, offset)`: at most `limit` records |
| A long list, page by page | `service.getPage(documentType, filters, order, after, size)`: the records and `next()`, the cursor for the next page (null at the end) |
| Every matching record | `Baobab.query(type).each(size, rows -> ...)`, or `BaobabPages.each` for typed lists; `Baobab.batches()` for large or slow work |
| A cursor page ("load more") | `Baobab.query(type).select(...).pageAfter(after, 50)` → `rows`, `more`, `next` |
| Rows as maps, no hydration | `baobabDB.getMapList(definition, filters, limit, offset)` |
| Joins, aggregates, reports | `Baobab.sql` |

Get a definition with `Baobab.meta().find("Task")`, which returns an `Optional`.

```java
var filters = List.of(
    new FilterCriterion("status", SqlFilterOperator.EQ, "Open"),
    new FilterCriterion("due_date", SqlFilterOperator.LT, LocalDate.now()));
List<Task> overdue = taskService.getList("Task", filters, 20, 0);
```

`SqlFilterOperator`: `EQ`, `LIKE`, `GT`, `GTE`, `LT`, `LTE`, `IN`. An empty `IN` matches nothing. Filter on fields with their own column.

Fetch relations explicitly:

```java
Task task = baobabDB.get(Task.class, name, Fetch.link("project"), Fetch.table("sub_task_items"));
```

Each fetched relation can add queries. Do not walk a graph per list row. Test real query counts.

`baobabDB.updateIf(definition, name, expected, changes)` updates only when the row still holds the expected values, and returns whether it did. Use it to claim work or settle racing transitions.

## BaobabDB writes

`baobabDB.save(...)` persists with metadata but skips service validation, hooks, `Version` history and cache invalidation. Use it deliberately, and own the coherence, audit and notifications yourself.

## Raw SQL

Tables are `tab<Document>`, fields are columns or keys in `additional_data`. This couples you to storage.

```java
List<Map<String, Object>> rows = Baobab.sql(
    "SELECT status, tenant_id, COUNT(*) AS projects FROM tabProject GROUP BY tenant_id, status",
    List.of());
```

- `Baobab.sql` is always tenant-scoped: it wraps your query and keeps the active tenant's rows, so **the query must select `tenant_id`**.
- **Only the outer result is filtered.** Give each joined table its own condition, or another tenant's values can appear:
  ```sql
  JOIN tabTask t ON t.project = p.name AND t.tenant_id = ?
  ```
- Bind values with `?`. Never build SQL from request text.
- It is read-only: one `SELECT` or `WITH`. `INSERT`, `UPDATE`, `DELETE`, DDL and `FOR UPDATE` are refused, and each query runs in a transaction rolled back afterwards.
- `Baobab.sqlAcrossTenants` is the explicit cross-tenant read. Require a reason and a permission check.
- `baobabDB.sql(definition, query, params, RawSqlMode.TENANT_SCOPED)` is the longer form; `PRIVILEGED` is for framework-internal reads.
- Raw SQL skips the document cache, record scopes, shares and field policies. Never expose an unrestricted SQL endpoint.
- A rule that reads then writes (stock, a balance, a counter) locks its record: `Baobab.transaction(() -> { Baobab.lock("Branch", name); ...; return null; })`. `lock` holds the row until the transaction ends, writes the SQL for the running database (never hand-write a table name; `baobabDB.table(type)` gives it quoted for PostgreSQL), and refuses outside a transaction. Lock several records in one fixed order.
- For a few fields of linked records, use `Baobab.linked("Task", task, "project.client", "project.client.city")`
  (REST: `GET /api/document/{type}/{name}/linked?paths=...`): up to 50 paths of up to 3 Links, the user's access
  applies, secrets and tables are refused, and records load batched per type. Do not load whole records for this.
- For columns, linked fields, formulas, groups and totals for a user, use `Baobab.query("Invoice")`
  (`.select("name", "customer.region").formula("net", "total - discount").where("status", "=", "Paid")
  .groupBy("customer.region").sum("total", "invoiced").count("invoices").rows()`, plus `total()`, `totals()`,
  `stream(row -> ...)`, `sql()`, `spec()`; REST `POST /api/query/{type}`). One SQL statement with the user's
  permissions, record limits, shares and hidden fields; link paths up to 3 deep, no child table rows; pages of at most
  1,000. Formulas: `+ - * /`, comparisons, `and or not`, `if coalesce round abs concat lower upper year month day`.
  See `docs/build/queries.mdx`.
- Saved reports (`docs/build/reports.mdx`): a Report record with source Query (a `Baobab.query` spec, runs as the
  viewer), SQL (one read-only SELECT with `tenant_id` and `:name` filters; reads the whole workspace, so writing needs
  `write_sql_reports` and running `run_sql_reports`) or App (a `BaobabReportSource` bean). Desk `/desk/reports/{name}`
  pages it; CSV, Excel (fastexcel, streamed) and PDF exports are background jobs that notify `baobab.report.ready` with a
  private file (folder `exports`, deleted after `baobab.reports.keep-files-days`, 30). Java
  `Baobab.reports().page/export/filters/sources`; REST `/api/reports/sources`, `/{name}` (title, description, source,
  filters), `/fields/{type}` (fields the caller may report on, for the builder), `POST /preview` (first rows of an unsaved Query report), `/{name}/filters`, `/{name}/rows` (`{columns, rows, total, totals, more, labels}`, counted on the first page
  only), `/{name}/export`. Exporting needs the `export` action (`BaobabRecordAccess.EXPORT`) on the report's type, or on
  Report for SQL/App; exports run on the `reports` queue. On PostgreSQL SQL reports run as a per-workspace read-only role
  with row-level security (`ReportSqlDatabase`; needs CREATEROLE): one shared `baobab_report` policy per table reading
  `baobab_report_login`, setup on its own connection (2 s lock wait, policy before grant), secret columns never granted,
  hashed login names, SCRAM verifiers, a server-wide connection cap. Setup runs in the background (at start, then every
  2 min while used) on its own 2-connection pool, only on tables needing it, with try-locks, a 30 s then 60 s back-off
  per locked table; a save waits at most 2 s for a running pass, else 409. Login `CONNECTION LIMIT` is
  `login-connection-limit` (10, all servers). Backup/BI logins need `BYPASSRLS`. SQL
  report Link columns are ids: join the linked table for names. Summaries sort Link columns by title. Typed `:name` binding (Link as UUID),
  `(:x IS NULL OR col = :x)` for optional filters, `tabTask` or `"tabTask"` both work. A filter not sent takes its
  default; one sent empty is "any". Pages, `/api/query` and previews share a limit per server and person. People who
  can't change Report see only reports they may run (`ReportRunScope`).
- Desk list exports are server jobs: `POST /api/reports/list/{type}/export {columns:[{key,label}], filters, order_by,
  descending, format}`, read through `Baobab.query` (caller-scoped; Link columns as titles), same writers and notification.
  List filters accept linked fields (`customer.status`) when the linked type is readable without record limits, and
  `under` / `under or self` as aliases of `descendant of`.
  Report Schedule (core document, `ReportSchedules`): Runs (Every day/weekday/week/month, Custom cron), At (half-hour
  Select), File, Send (Only when it has rows), Filter values JSON (left-out filters take their default each run). Runs as
  (`run_scope`): "The person who saves it" (default; `run_as`, server-kept with `next_run_at`/`last_*`; saving checks they
  may run and export it) or "The workspace" (every record, via `BaobabSecurityService.callAsWorkspace`; any save needs
  the `run_as_workspace` right on Report Schedule, rechecked as `run_as` at every run; with no rule the file is shared with `run_as`; audit detail `run_scope`). A minute sweep (`baobab.reports.schedule-cron`) claims due rows with `updateIf`; job `baobabReportSchedules.run` on
  the reports queue exports via `ReportExports.exportReport`. Delivery is Notification Rules on Report Schedule with the
  `Report sent` trigger (`NotificationRules.reportSent`): recipients they resolve get a Read share of the file until files
  are purged; templates may use `{{ data.report|schedule|rows|format }}` and `{{ link }}`; with no rule, Runs as gets
  `baobab.report.ready`. Run now: `Baobab.reports().runSchedule(name)`, `POST /api/reports/schedules/{name}/run`. Who gets it and past runs:
  `Baobab.reports().delivery(name, runs)`, `GET /api/reports/schedules/{name}/delivery?runs=10` (rules only for readers of
  Notification Rules, a file only for those who may open it); the form's Delivery tab, Send to... and Choose filter values use them. Builder (Desk, `features/reports/builder/`):
  fields dragged onto columns (Angular CDK drag-drop), `+ Formula` columns (`QueryFormula` functions), date columns as
  `year(...)`/`month(...)`/`day(...)`, an explicit `group_by` from the columns ticked Group by, and Link conditions
  picked by search. `report-model.ts` reads and writes the Columns JSON; edit it, not the panes, to change the format.
  Apps ship reports as `baobab/reports/*.report.json` keyed by `report_key` (`ShippedRecords`, like print layouts).
- For SQL that answers a user, start from `Baobab.readable("Task")`: put `ids()` in `t.id IN (...)` for every joined type, leave `hiddenFields()` out of filters, search, sorting and totals, and return rows from `load(ids)`.

| | Document API | Raw SQL |
| --- | --- | --- |
| Hooks, validation, history | Yes | No (reads only) |
| Cache | Used | Bypassed |
| Joins, aggregates | No | Yes |
| Depends on storage layout | No | Yes |
| Best for | Single records, short lists, every write | Reports over many rows |

## Tenant and cache

Tenant-scoped work needs a trusted `TenantContext`. Requests set it; jobs and async hooks restore it. To work in a tenant from a background thread:

```java
TenantContext.runAs(TenantContext.system(tenantId), () -> { /* ... */ });
```

A thread you start has no tenant, user or permissions. Hand them over:

```java
BaobabExecution context = BaobabExecution.capture();
executor.execute(() -> context.run(this::work));
```

The document cache is per server; every eviction and clear is repeated on the other servers at once by a site event (`SiteWideCacheManager`, topic `baobab.cache-dropped`), so only a server cut off from Redis lags, up to `baobab.cache.ttl`. A direct SQL write can leave it stale. Its size is limited by `baobab.cache.max-entries` and `baobab.cache.max-size`, and `baobab.cache.ttl` sets the lag.

Apps cache their own results with Spring: `@Cacheable("rates")` keeps entries apart by workspace. Add `cacheManager = "cacheManager"` to share them. `Baobab.cache().workspace(name)` and `.shared(name)` return Spring `Cache` objects. Those are in each server's memory.

For a cache every server shares, use `Baobab.cache(name)` (Redis, `docs/build/shared-caches-and-locks.mdx`): `get(key, Type.class, ttl, compute)` computes a miss once for the whole site, `put`, `evict`, `clear`, `perUser()`, `siteWide()`. Values are JSON with a required expiry; over 1 MB they are not kept, expiries over 7 days are shortened. Kept apart by workspace, not by permission: cache only what everyone reaching the code may see, or `perUser()`. `Baobab.locks()`: `tryAcquire(name, lease)`, `acquire(name, lease, waitUpTo)`, `withLock(name, lease, work)` (renews), `once(key, within, action)`, `siteWide()`. A lock stops work running at the same time; work that must never happen twice still needs a database claim. `Baobab.siteEvents()`: `publish(topic, Map)` (ids only, 16 KB), `publishSiteWide`, `subscribe(topic, handler)` or `@BaobabOnSiteEvent(topic)` on a bean method taking `SiteEvent`; handlers run on virtual threads as the framework in the event's workspace; not a queue (a cut-off server misses it). Names: letters, digits, `.`, `-`, `_`, starting with the app (`billing.rates`); `baobab.` is the framework's.

Cached methods: `@BaobabCached(name, ttl = 600 /* seconds */, scope = WORKSPACE|USER|SITE)` on a bean method puts its result in `Baobab.cache(name)` (single compute site-wide, JSON, generic return types kept, checked exceptions pass through, runs inside @PreAuthorize/@BaobabCan so cached answers never skip checks, void refused, self-calls skip the proxy); key = arguments JSON (`BaobabCached.Key.of(args...)` for `evict`), hashed past 200 chars. `Baobab.cache(name).get(key, java.lang.reflect.Type, ttl, compute)` reads generic types.

Short-lived values: `Baobab.ephemeral(name).keptFor(d)` (10 min default, 1 s–1 day, ≤64 KB text): `issue(value)` → 256-bit token (only its hash stored), `take(token)` (atomic, once), `peek(token)`; `put/putIfAbsent/get/remove(atomic read+delete)/removeIfEquals/delete` by your own key (≤200 chars, no spaces); `issueCode(subject[, digits 4–10])` → number code (hash only, replaces earlier), `checkCode(subject, code)` (true once; 5 wrong tries remove it); per workspace, `inWorkspace(ws)`, `siteWide()`. Used by password reset links.

Direct Redis: `Baobab.redis(app)` → `BaobabRedis`: `command(cmd, key, args...)` (one-key commands only; KEYS/SCAN/FLUSHDB/RENAME/*STORE refused; DEL/EXISTS/MGET one key), `script(lua, keys, args)` (KEYS scoped; touch only those), `key(name)`, `siteWide()`, `inWorkspace(ws)`, `available()`, `keys(limit ≤500)` → `List<KeyInfo(name, type, millisLeft)>` (bounded SCAN, no values; for looking, not per request). Task demo: `TaskActivity.workedOn` / `GET /api/task/portal/projects/{name}/last-worked`. Keys under `<prefix>:<workspace>:app:<app>:`. Results Long/String/List/null. Needs Redis (else `BaobabConfigurationException`); not a security boundary. Prefer the shared parts first.

Permits (at most N at once across servers): `Baobab.locks()[.perUser()|.siteWide()].tryPermit(name, atMost, lease)` → `Optional<BaobabPermit>` (AutoCloseable; check-and-claim is one Redis step; places lapse with the lease, `renew()` starts a new one; ≤10,000). Report pages use it (2 per person).

Site events after a save: `Baobab.siteEvents().publishAfterCommit(topic, data)` sends once the transaction commits (now outside one; nothing on rollback; send failures logged). Framework topic `baobab.workflows-changed` re-reads a workspace's workflows on every server (5-minute expiry as the safety net); the Organization app sends `organization.people-changed` / `organization.settings-changed`, folded to one a second.

Rankings: `Baobab.rankings(name).add(member[, amount])` → new score; `.top(n)` → `List<Ranked(member, score)>` highest first (≤1,000); `.score(member)`, `.remove(member)`; keeps the highest 1,000 (`keeping(n)` ≤10,000, lowest dropped); lapses 30 days after last change (`keptFor` ≤400 days); period in the name for per-period rankings. Unique counts: `Baobab.uniques(name).add(member)` → new today; `.count()`, `.countOn(date)`, `.countLastDays(n)` (each member once); days in the workspace time zone, kept 90 days (`keepingDays` ≤400); Redis HyperLogLog (12 KB/day, ~0.8% error, cannot list members). Both per workspace unless `siteWide()`.

Usage: `Baobab.usage()` → `signIns()` (System Manager; `SignIns(today, lastWeek, lastMonth)`, people once a day, password and directory sign-ins only), `mostOpened(n)` / `myMostOpened(n)` → `List<Ranked(member = document type, score)>` (≤50; workspace keeps 500 for 90 days, each person 30), `opened(type)`, `seenThisWeek(type, name)` (people who opened the record in 7 days; Track Views types only, else -1; needs record read). Desk reports openings itself (once per type per 30 s) and orders its top-bar search by `myMostOpened`, which also fills the sidebar's Frequent group (top 5, from 2 types) and the `MostUsed` home block. REST: `GET /api/usage`, `GET /api/usage/mine` (visible types only), `POST /api/usage/opened/{type}` (read access, 120/min), `GET /api/usage/seen/{type}/{name}` → `{people}` (shown on the Activity tab).

Cache counts: `Baobab.servers().caches()` → `List<CacheUse(name, hits, misses, scopes)>` summed over servers since start; `clearCache(name)` → entries dropped in every workspace and person. REST `GET /api/system/caches`, `POST /api/system/caches/{name}/clear` (main-workspace System Manager). Desk: System Settings → Servers → Shared caches, and the Usage tab.

Coalescing: `Baobab.coalesce(name).atMostEvery(Duration).run(Runnable)` → boolean started; at most one run per window across servers plus one trailing run if called again meanwhile; background thread, caller's workspace and identity; per workspace unless `siteWide()`; window 5 s default (100 ms–1 h); work must read current state; for must-happen work wrap `jobManager.enqueue(...)`.

Streams (durable, ordered, consumer groups): `Baobab.streams().named(name).add(Map)` → id (≤64 KB JSON, keeps ~100,000; `keepingAbout(n)`), `.read(after, count)` → `Page(events, next)` for the current workspace, oldest first, ≤1,000. `@BaobabOnStream(stream, group)` on a bean method taking `StreamEvent` (`id`, `workspace`, `data`, `at`, `text(k)`, `number(k)`), or `Baobab.streams().handle(stream, group, handler)`: each group gets every event once, shared among servers, run as the framework in the event's workspace; a throw retries after a minute on any server; after 5 tries it moves to `<name>.dead`. Handlers must be idempotent. Site events are for hints to running servers; streams for work that must happen.

Who has a record open: `Baobab.presence().here(type, name, editing)` (returns the others: `Here(user, editing, since)`, longest first, at most 50; repeat every 20 s, gone after 45 s), `leave(type, name)`, `who(type, name)`. REST `PUT|DELETE /api/presence/{type}/{name}` (`{"editing"}` → `others` with display `name`, `heartbeat_seconds`) needs read access to the record, else 404. Hints (type and name only) on `/user/queue/presence` when someone arrives, leaves or starts or stops editing. Desk shows avatars beside the record title and a triangle when someone else has unsaved changes. Store SPI: `entryPut/entries/entryDelete` (a group of entries, each with its own expiry; Redis hash with field expiry).

Live progress of long work: `Baobab.progress(key)` (key `[A-Za-z0-9:._-]{1,200}`, per workspace) gives a `BaobabProgress`: `start(total|-1, message)`, `add(n)`, `set(n)`, `say(message)`, `finish(message)`, `fail(message)`, `shownTo(userId)`, `read()`. Kept a day in the shared store; sent to its owner on `/user/queue/progress` (thinned: new percent, line or finish at once, else at most once a second). `GET /api/progress/{key}` for the owner or a System Manager, 404 otherwise; web SDK `getProgress(key)`. `at(done, total, message)` sets all three at once, for resumable jobs that work out totals per slice. Desk's top bar lists running work from these messages; imports use `import:<id>` (shown to the starter) and report/list exports `export:<job>`.

Counters every server shares: `Baobab.counters().named(name)` gives a `BaobabCounter` with `add(key[, n])`, `get`, `getAll(keys)` (at most 1,000), `reset`, `keptFor(duration)` (30 days by default, from the first add), `siteWide()`, `inWorkspace(name)`. `Baobab.counters().recordChanges(type)` moves on after each committed save or delete of the type (Baobab's own writes and `Baobab.realtime().changed(type)`); use it in cache keys so a cached answer lasts exactly until the records change. Home numbers and the My approvals badge are cached this way.

Rate limits every server counts together: `Baobab.limits().rate(name, max, window)` (sliding window) or `.attempts(name, max, window)` (lockout from the first try). `hit(subject[, cost])` returns `LimitResult` (`allowed`, `remaining`, `retryAfter`, `resetAfter`), `require(subject)` throws `BaobabLimitReachedException` (429, BB-19, `Retry-After`), `peek`, `reached`, `reset`, `siteWide()`, `allowing(n)`. Refused hits are not counted; subjects are hashed. On REST methods and `@BaobabMethod`s: `@BaobabRateLimit(max = 10, seconds = 60, by = PERSON|WORKSPACE|ADDRESS, name = "")`, answers carry `RateLimit-Limit/Remaining/Reset`; system execution is never limited.

## Performance

Use `limit` 20 by default, count in the database rather than the browser, and index what you filter on. H2 results say nothing about PostgreSQL.

## Main-record imports

Desk's list toolbar opens Import. Desk and `/api/imports` use the same server application service.
CSV/XLSX -> upload -> explicit mapping/ignore -> background check -> review -> Start -> background results.
Only writable tenant-scoped main app documents; child/core/virtual documents and attachments are excluded.
Task updates preserve existing sub-task rows. Insert uses normal naming; Update requires `_target` name/ID.
Blank update cells preserve values unless a mapped field is explicitly selected for clearing. Links resolve
existing scoped names/IDs. Imports require READ and CREATE/WRITE, apply field/record policies, and restore
current persisted submitter identity for each background row. Provider-only users are unsupported for now.
Each row and successful checkpoint commit together; Cancel preserves successes, Resume skips successes.
No bulk undo or exactly-once guarantee for external hook effects. Error corrections are new imports.
Limits: 5 MiB source, 32 MiB expanded XLSX, 5000 rows, 128 columns; no formula evaluation or macro workbooks.
See `docs/build/data-import.mdx` for the exact API and conversion rules.

Import templates contain three sample records. Desk supports drop/choose upload, comma CSV and the first
XLSX sheet, with three initial preview rows. Errors use the existing popup service and highlight the report
button. Imports enqueue shared framework Background Jobs; there is no separate import scheduler. The
shared runner supports fair bounded resumable chunks. Production parsing streams to bounded database
batches; XLSX shared strings spool to temporary disk storage. Display rows abbreviate long cells, while
execution/error downloads retain full source values. The current 5 MiB/5000-row limits remain deliberate.

## Read-only execution/evidence and summary lists

Core schema responses include derived `read_only` ownership metadata. Server-managed jobs, exceptions,
versions, metrics, installation state/history, workflow evidence and bot runs reject generic
REST create/update/delete/method calls, even with broad role grants. Trusted services remain writable.
Developer custom execution/evidence submission uses JobManager/BaobabExceptionLogger; no generic REST
enqueue/log creation API. Configuration and user content retain their intended administration APIs.

`GET /api/document/ExceptionLog?fields=name,title,level,source,occurrences,last_seen` selects 1–32 distinct
physical/system columns. JSON/child fields and invalid names are rejected. Permissions, record scopes,
filters, ordering, total counts, secret removal and field policies still apply. Without value-dependent
policies/custom storage, SQL fetches only selected columns. When policies need full record context or
storage is virtual/custom, use the normal full-record read, apply policies, then retain selected fields.
This fallback is intentional; do not trim fields before policy evaluation.

Link picker search (`/api/core/document/{type}/options?q=`): one or two letters add `SqlFilterOperator.RECENT` (newest 10,000 via the (tenant_id, modified_at, created_at) index, applied in the planner's FROM as `recent_rows`); three or more use the trigram indexes on all rows. `RECENT` is code-only and top level.
