---
name: baobab-background-work
description: Run work outside the request in Baobab, publish events and send notifications. Use when adding async hooks, @BaobabJob background or scheduled jobs, JobManager, notifications (system/Desk inbox, email, webhook, custom channels), realtime messages, WebSockets, metrics, or ExceptionLog entries, or when deciding whether work must survive a restart.
---

# Baobab background work and realtime

Optional browser examples are `baobab-apps/baobab-java-rpa-playwright` (native Java app) and `baobab-apps/python-rpa-selenium` (standalone Python project, not an installed app). Generic scaffolds are browser-neutral. Keep worker/ingress services alive and submit finite runs per stable business key, not infinite browser steps. Optional AutomationSchedule UTC intervals have explicit overlap/catch-up policies; paused/waiting/reconciling runs still count as active.

Automation Desk includes tenant-wide aggregates, explicit in-app/Python/external runtime kinds and authenticated worker heartbeats (online within 90s). `Context.attach_file` reuses normal private File upload with ordinary permissions and run/step evidence; `Context.log_exception` queues the existing best-effort asynchronous ExceptionLog pipeline. Evidence requires a live owned assignment and is hidden from viewers. Python Client `get_document/save_document` uses the normal lifecycle API; grants never bypass document/File permissions. The optional Browser Demo worker must outlive Desk and is controlled separately, not by closing its browser.

Opt-in automation uses contracts in `sdk/java/rpa` (compatible package `com.baobab.core.automation`), independent clients in `com.baobab.rpa`, `sdk/python/rpa`, core orchestration and server routes. Enable `baobab.automation.enabled=true`; HTTP requires `experimental-1`. Bounded dispatch/recovery starts on application-ready unless disabled. Native apps supply steps, providers and deliveries; timed starts are Scheduled Jobs that call `Baobab.bots()`. Native bots are ordinary app code; independent projects use the Java or Python SDK. Operators publish external bots with `POST /api/automation/bots` (`{definition}` or `{descriptor, principal, runtime}`), which also grants that tenant/principal. SDKs have typed failures with explicit effect certainty and single-source versions. Apps call `Baobab.bots()` (the `AutomationManager` contract: start, get, busy, pause, resume, stop, updateData) from any code, including another bot's step; external Java uses `AutomationClient`, the same contract. A run acts as the user who started it (give each bot its own user with the roles it needs); permission checks in steps use that user's stored roles. The Python SDK is on hold and still speaks the previous protocol. Guarded data updates require a safe state and exact revision. Run-owned sessions use exclusive account resources; optional `resourceKeyInput` selects a canonical opaque credential reference, never a password. Independent Python local locks coordinate only a shared host directory, not arbitrary hosts. Engine tables come from `baobab-core/src/main/resources/com/baobab/core/automation/automation-changelog.yaml`, applied on start through Liquibase and skipped when unchanged (`baobab_applied_changelog` key `framework:automation`); never edit an applied changeset, add one. A run is one row with indexed columns (state, current `implementation`, `wake_at`, `retry_at`, `deadline_at`, `lease_until`, `parent_run`/`root_run`, `reference_type`/`reference_name`) and child tables for attempts, journal (history), receipts, events, deliveries, evidence and late results; JSON values are capped at 1 MiB each, so large outputs belong in Files. The dispatcher asks only for runs due now, so paused and waiting runs cost nothing; workers claim through an index on implementation, so another bot's backlog never blocks them. `RunOrigin` records a parent run or reference document at submission. Starting a run about a document needs WRITE on that document within record scopes (`referenceType` + `reference` name or id; stored as the document id); without one, the workflow's optional `startRoles` or an automation operator. Children pass `parentRun`; the run keeps `parentRun` and `rootRun`. Java: `AutomationManager.start(..., StartOptions.about(type, name))` or `StartOptions.childOf(run)`; Python: `Client.start(..., reference=(type, name), parent_run=...)` and `Client.runs(...)`. When automation is enabled, runs and bots are read-only documents `AutomationRun` and `AutomationBot` (module `core`, adapters `automation-runs` and `automation-bots`): list and filter them through `/api/document/...` with equality filters; run input, data, outputs and checkpoint show only to operators; writes are refused. Seeing runs needs `read` on AutomationRun; starting, controlling and publishing needs its `operate` action. `Automation Operator` and `Automation Viewer` are seeded with them; never check role names. Desk shows a record's runs in the activity panel's bot tab, and operators publish external bots from their rpa.json on the Automation page (`POST /api/automation/bots` with a descriptor, which derives `name.step@version` ids). Definitions may carry `title`, `description`, `documents` (types the bot works on) and `triggers`: `{"on":"document","document":"Invoice","events":["insert","update"],"when":{"status":"Approved"}}` starts a run once when a save makes the document match, written to `baobab_automation_inbox` in the save's own transaction (a broken trigger never fails the save); `{"on":"poll","document":"Invoice","when":{"status":"Pending"},"everySeconds":300,"limit":100}` starts one run per matching document per document version. Trigger changes reach other servers within 10 seconds. Message queues, webhooks and other sources implement `AutomationIngressAdapter` (core, no broker library): `start(submitter)` receives an `AutomationSubmitter`; acknowledge the message only after `submit(...)` returns; a repeated business key is accepted once. Find bots through `/api/document/AutomationBot`, `AutomationManager.bots()` or `@baobab/web`'s `bots()`; filter runs about a record with `reference_type` and `reference_id`, or `reference_name` (resolved on the server as the caller); each shows its owning app for native bots. Start by name without a version for the latest. A parent step starts children with `Context.start_bot(bot, key, ...)` (idempotent by key; `linked=False` starts an independent run), returns `waiting(event_key="children")`, and is woken when its last child finishes (`child:<id>` arrives for each one); read results with `Context.children()` and `get_run`. Desk's bot tab lists the bots whose `documents` include the record's type and starts them about it. `@baobab/web` has `bots`, `startBot`, `run`, `runs` and `controlRun`. H2 PostgreSQL-mode tests are a dialect mock; run the suite against real PostgreSQL before relying on locking.

Pick by whether the work must survive a restart.

| | Async hook | Background job |
| --- | --- | --- |
| Trigger | A lifecycle event, after commit | `JobManager`, or a schedule |
| Stored | No, in memory, lost on stop | Yes, a `BackgroundJob` record |
| Runs as | The user who saved | The system, in the queuing tenant (`security.callAsUser` or `callAsWorkspace` inside a job to choose) |
| Retries | None | Failed jobs stay Failed; resumable chunks opt into interruption recovery |
| Use for | Notifications, cache warming | Imports, reports, recalculation, sync |

Neither is an outbox. For guaranteed delivery, store the intent in a document in the same transaction and have a scheduled job send and mark it.

Failures appear in `ExceptionLog` with source `hook`, `job` or `async`.

## Work at the same time: `Baobab.async()`

For waits (other systems, database, files) inside a request, hook or job. Runs on virtual threads as the caller
(workspace, user, permissions, audit, request id), 30 s limit unless `within(...)` (max 1 h). Immutable fluent
`AsyncRun`: `name("crm.push")`, `within(Duration)`, `limit(1..100)`, then one of:

- `group()`: `try (var g = Baobab.async().group()) { var a = g.fork(...); g.join(); a.get(); }`; first failure or the limit stops the rest; Baobab exceptions are thrown as they are. `close()` stops the rest and waits up to 5 s for started forks to end; work that ignores interruption is logged and keeps its place. Forks don't share the caller's transaction.
- `each(items, item -> ...)`: `List<Outcome<T>>` in order, `limit` at a time (default 10), max 10,000 items; `eachOrFail` throws the first failure.
- `call(() -> ...)`: `Outcome<T>` with `get()`, `orElse`, `timedOut()`.
- `background(() -> ...)` / `afterCommit(() -> ...)`: not kept; failures to ExceptionLog (source `async`); when the name is full, `whenFull(REFUSE|RUN_HERE|WAIT)` decides (REFUSE throws `BUSY`, 503, or logs for afterCommit).
- `job(bean, method, args)`: a `@BaobabJob` method in memory after commit as the workspace; becomes a real background job when full (JobContext methods always do).

Not for processor-heavy or must-happen work: that is a background job. No REST by design. `BaobabExecution.capture()`
remains the low-level way to carry context to your own threads.

## Background jobs

A public method on a Spring bean, taking nothing or one `Map<String, Object>`:

```java
@Component("monthlyStatements")
public class MonthlyStatements {

    @BaobabJob
    public void generate(Map<String, Object> args) {
        String month = (String) args.get("month");
        // Load records, build each statement, save results.
    }
}
```

Name the bean, because the queued job refers to it. Queue from a service, method or hook:

```java
String jobName = jobManager.enqueue("monthlyStatements", "generate", Map.of("month", "2026-10"));
```

`com.baobab.core.job.JobManager`. Arguments are stored as JSON, so pass identifiers and small values, not documents. Only `@BaobabJob` methods can run. Jobs run with **system privileges**: no permission checks, scopes or field policies.

Status goes `Queued`, `Running`, then `Completed` or `Failed`, with a stack trace on failure.

Write jobs that are:

- **Idempotent**: running twice is safe. Skip what already exists.
- **Progress-recording**: write per-row outcomes to your own documents.
- **Bounded**: resumable jobs yield small chunks through `JobContinuation`; legacy jobs occupy a worker until they return. Default allocations are short1/normal2/long1, with fair turns across tenant/owner lanes per queue.

## Work over many records: `Baobab.batches()`

For "every matching record" or "many people", never `getList(type, filters, 5000, 0)`: that reads the first 5,000 and says nothing. Use a batch, which reads a page at a time in one resumable job:

```java
Baobab.batches().over("Invoice", filters).pageSize(200).label("Remind overdue")
        .run("invoiceReminders", "send", Map.of("template", "overdue"));   // bean method send(BatchPage) -> BatchOutcome or void
```

`.select("a", "b")` reads narrow rows (`page.rows()`, with `id`) through the query builder. Page sizes are fitted (0 = `baobab.pages.size`, >1000 = 1000), never refused. Size rule: reads never fail or cut quietly for size (page, stream, batch); load waits its turn; only one request's input (ids, named recipients, 64 KiB args) may be refused with the number. Test with `-Ptight` (every page/queue limit at 1–2). Pages follow the id (none missed or repeated while records change); the job saves its place after each page and resumes after a restart (the interrupted page runs again, so make a page safe to repeat); a page that throws is tried up to 5 times (1, 2, 4, 8 s apart; `page.attempt()`, `page.lastAttempt()` to record what was not reached before rethrowing); `page.last()` marks the final page. The read and the count are retried the same way; `.whenFailed("method")` calls `method(Map<String, Object> arguments, String reason)` on the same bean once when the batch gives up, to settle what it was doing (large notifications use it). A source's empty page with a next key carries on. Read as the starter (record limits, hidden fields) unless `.asSystem()`. `from("bean")` reads from a `BaobabBatchSource` bean (`next(args, after, size)`). Arguments ≤ 64 KiB, pages 1 to 1,000. In code, `BaobabPages.each(reader, filters, size, page -> ...)` / `all(...)` read every record in pages; `CappedReadsTest` fails the build on a new fixed-number read in core or server.

Shapes that work: a bulk import that stores the file, queues with its id, validates rows and saves through services; a month-end run skipping customers already done; a nightly sync upserting by external id.

## Scheduled jobs

```java
@BaobabJob(schedule = "0 0 1 * * *", description = "Pulls changed customers from the CRM.")
public void syncCustomers() {
    // ...
}
```

A Spring cron with seconds (`second minute hour day month weekday`), or `@hourly`, `@daily`, `@weekly`, `@monthly`, in the server's time zone.

Each becomes a **Scheduled Job** record named `<bean>.<method>`, with its next and last run. Each run also appears under Background Job.

In Desk, administrators can press **Pause** / **Resume** (they switch **Enabled** and save), and edit **Schedule**. An edit survives restarts and releases. A job whose schedule still equals the code's default follows a new default. A method removed from code is switched off as `Not found in code`.

A job receives `scheduled_job` and `scheduled_at` (the slot it is for) in its `Map` argument; key once-per-slot work by them. To start a bot on a schedule, call `Baobab.bots().start(...)` from such a job (see the automation paragraph at the top); there is no separate bot scheduler.

**A scheduled run always runs in the `default` tenant**, because scheduled jobs belong to the installation rather than a tenant. To work in another tenant, wrap the work in `TenantContext.runAs(TenantContext.system(tenantId), ...)`, once per tenant.

Built in:

| Job | Default | Does |
| --- | --- | --- |
| `exceptionLogRetention.purgeExpiredLogs` | `@daily` | Deletes entries older than `baobab.exceptions.retention-days` (14) |
| `backgroundJobCleanup.purgeFinishedJobs` | `0 30 2 * * *` | Deletes completed jobs after 7 days, failed after 30 |

## Job configuration

| Property | Default | Effect |
| --- | --- | --- |
| `baobab.jobs.poll-interval` | `10000` | Milliseconds between checks; a job added on this server starts once committed, without waiting. A check first asks once whether anything waits and backs off while idle |
| `baobab.jobs.idle-poll-max` | `60000` | Longest idle wait, for a missed message only: jobs added on another server wake the others at once (`baobab.jobs-waiting` site event, one per 100 ms per server however many jobs; `JobWorker.wake()`) |
| `baobab.jobs.queues` | `short:1,normal:2,long:1,reports:2` | Workers per queue (`reports`: report and list exports). A running job uses two pooled connections, so startup fits them into `baobab.datasource.maximum-pool-size` and warns when it lowers them |
| `baobab.jobs.initial-delay` | `5000` | Before the first poll |
| `baobab.scheduler.tick-interval` | `30000` | Between checks for due jobs |
| `baobab.scheduling.enabled` | `true` | `false` stops the worker and scheduler on this server |
| `baobab.jobs.completed-retention-days` | `7` | |
| `baobab.jobs.failed-retention-days` | `30` | |
| `baobab.async.background-limit` | `5000` | Background tasks (async hooks, `Baobab.async()`) per server; past it the name is full |
| `baobab.async.queue-wait-seconds` | `30` | A name whose oldest waiting task waited this long is full |
| `baobab.async.limits` | empty | `name:n,...` caps per name; built in `hooks` (half the DB pool, 7 by default), `reports.setup:1`, `tree.fill:1` |

Async hooks run through `Baobab.async()` (name `hooks`, 10 min limit). Waiting work queues per workspace, taking turns. When the name is full (oldest wait over 30 s, or 5,000 tasks), an AFTER_SAVE or workflow hook becomes the job `baobabAsyncHookReplay.replay` and runs later as the saver with the event kept: the record as saved and its previous version (both under 48 KiB, else the current record with no old version; `metadata.replayed` = `event`|`current`; in-memory shared state is not kept); delete hooks run on the saving thread. Audit and Exception Log use separate bounded evidence executors and never fall back to caller-thread writes.

Several servers share database job claims and execution fences. Fair turns rotate within each workload queue by tenant/owner.

Limits:

- Stale unlocked resumable jobs recover; ordinary interrupted jobs fail without replay. A live execution keeps its database fence, including while ignoring timeout interruption.
- A run missed while every server was down runs once, not once per missed time.
- Jobs do not start while an upgrade holds the maintenance gate.

## Realtime

Hints reach people on every server: each publication is relayed to the other servers as a site event (`baobab.realtime`) and delivered there with their own checks. After a save or delete commits, Desk pages that show that document type are told its type and nothing else, and load again with each person's own permissions. Records changed with SQL need `Baobab.realtime().changed("Task")`. Every other message is published deliberately, by a hook or service:

```java
realtimeService.publish(RealtimeDispatchRequest.builder()
        .document(project)
        .category("project.saved")
        .title("Project updated")
        .message("Project " + project.getProjectName() + " was saved.")
        .actionUrl("/desk/app/Project/" + project.getName())
        .payload(Map.of("status", project.getStatus()))
        .build());
```

`.document(...)` targets its tenant and adds its identity; `.userId(...)` targets one user. A request with no audience is rejected. Packages: `com.baobab.core.realtime`.

Publish from an async `AFTER_SAVE` hook. `publish` is **not** an after-commit wrapper: inside a transaction it can announce work that later rolls back.

Messages are not stored. For anything that must persist, save a record first, then publish a prompt to refetch. Clients should treat a message as a hint and define reconnection and missed-event handling.

Listening in-process, with no save-hook dependency: implement `BaobabRealtimeListener` (`supports`, `onPublished`), or use `@EventListener` on `BaobabRealtimePublishedEvent`. Calling `RealtimePublisher` directly skips shaping and listeners.

### Transport

STOMP at `/baobab-ws`, with the deployment prefix. Destinations `/topic`, `/queue`, `/app`, `/user`. The proxy must forward WebSocket upgrades.

| Rule | Detail |
| --- | --- |
| Connecting | Session cookie, bearer token or machine client; anonymous refused |
| Tenant | Browsers pass `?tenant=<id>` on the URL |
| Origin | Same-origin only. Others go in `baobab.realtime.allowed-origins` |
| Subscribing | Own `/user/...` and own `/topic/tenant/<tenant>/...` only |
| Publishing | Clients cannot send |
| Document events | Only users who may read that document type, checked on delivery |

Record scopes do **not** apply to events, so keep confidential values out of titles and messages.

The broker is in-process. With several servers, a message reaches only subscribers on the publishing server, even with shared sessions.

## Notifications (experimental)

Experimental: the API, rules and Desk screens may change. For messages people must see later, use notifications, not raw realtime. They are stored, delivered per channel and recipient, retried and logged.

```java
Baobab.notify("task.assigned")                     // or inject BaobabNotifications
        .channels("system", "email")               // default: system (Desk inbox) only
        .to(Recipient.user(task.getAssignedTo()), Recipient.role("Supervisor"))
        .subject("New task: {{ doc.subject }}")
        .body("<p>Due {{ doc.due_date }}</p>")     // text is derived when omitted
        .document(task)                            // {{ doc.* }}, link, owner/field recipients
        .key("task-" + task.getName())             // suppress repeats for an hour
        .send();                                   // after commit; sendNow() in jobs/scripts
```

- `Baobab.notify(event)` sends a declared event, whose wording admins can change. `Baobab.notification()` starts one without an event, with the subject and body in code.
- Recipients: `user`, `role`, `owner()`, `field(name)`, `email`, `phone`; apps add kinds with `BaobabRecipientResolver`.
- Templates are `{{ doc.x }}`, `{{ data.x }}`, `{{ recipient.full_name }}`, `{{ event }}`; values are escaped in HTML; no logic.
- Channels are `NotificationChannel` records (Settings in Desk): `email/smtp`, `email|phone/http` (one `phone` type: SMS, WhatsApp or other per provider; old `sms`/`whatsapp` names map to `phone`) (generic HTTP gateway described in settings: url, body with `{{ to }}`-style placeholders, auth, message_id), `webhook/http` (HMAC `X-Baobab-Signature`). Private addresses are refused unless `baobab.notifications.http.allow-private-addresses`. The `system` type (Desk inbox) needs none. Prefer a gateway preset over a vendor-specific channel.
- New channel types or providers (chat, queues, vendor SDKs) are `BaobabNotificationChannel` beans in apps, which bring their own client library. Throw `BaobabNotificationException` `REJECTED` (final) or `SEND_FAILED` (retried). Override `label()`, `typeLabel()` and `settingsExample()` (every key `send` reads): Desk's channel form shows them. Only the provider reads the record's settings; the dispatcher passes them as `ChannelSettings` with the decrypted secret.
- Declare events as `NotificationEvent` beans (they appear in the template Event list). The framework ships default templates (job failed, import finished, password changed) and rules (welcome new users, branding changed, API secret set) from `baobab-server/src/main/resources/baobab/data/framework/`, loaded once per workspace by `AppDataLoader` like app seed data. Before writing Java for "notify when X is saved", use a Notification Rule.
- Template and rule bodies are Text Editor fields; FreeMarker tags there use square brackets (`[#if]`), detected automatically.
- Announcements: `.banner(Duration|Instant)` on the builder also shows the notice across the top of Desk until closed (marks read) or ended; `Recipient.everyone()` reaches every enabled user, paged like a role. Desk's Announcement document (Send/Withdraw, needs Notification send) is the history; reads `GET /api/notifications/banners` (newest 3 + count) and `inbox?announcements=true`. Ended copies purge after `baobab.notifications.banner-retention-days` (14).
- Pop-ups: `.dialog(Duration|Instant)` shows the notice as a window when Desk next opens (`GET /api/notifications/dialogs`, ≤3, warnings first); `.acknowledge()` means no Close, only "I've read this" (`POST .../inbox/{name}/acknowledge`; reading in the bell does not count; audit action `notification.acknowledged`; Announcement.acknowledged counts); `.action(label, "/desk/...")` adds one button, link must start with `/`. Remind me later (`POST .../remind-later`) lasts until the next successful sign-in (a `BaobabSignInEvent` listener) or 4 h. Body keeps simple formatting only. React to confirmations with an AFTER_SAVE hook on UserNotification checking `acknowledged_at`. Announcement field **Shown as** = Banner | Pop-up. Task example: `ProjectService.activate` pops up "Open project" for task assignees.
- People mute events/channels (NotificationPreference, `/api/notifications/preferences`); muted deliveries are Skipped. Use `NotificationEvent.asMandatory()` or builder `.mandatory()` only for messages that must arrive.
- Notification, NotificationDelivery, NotificationPreference and UserNotification are server-managed. REST: `POST /api/notifications` needs the `send` action, `send_external` for other channels or raw addresses; `/api/notifications/inbox` is the caller's own inbox; `GET /api/notifications/recipients?q=` finds people and roles.
- Desk's bell reads the inbox; the WebSocket carries only an id hint (category `notification`).
- Declare events as `NotificationEvent` beans (`of(name, label).about(type).subject(...).body(...)`) and send `notify(event)` without wording; admins override it with NotificationTemplate records (engine `simple` or sandboxed `freemarker`). Wording precedence: `template(name)`, explicit subject/body, event+channel template, event template, event defaults.
- NotificationRule records send without code: triggers New, Save, Value change, Delete, Days before/after a date field; JSON conditions; recipient lines `owner`, `field:x`, `role:x`, `user:x`, `email:x`, `phone:x`. Prefer them over hooks for plain "tell someone when" needs.
- Large audiences: up to `inline-recipients` (100) people are written with the change; more are written by a batch, `baobab.pages.size` (200) a page, users from roles and names as one SQL condition (each person once), and the status settles when the last page is written. **No audience cap**; one request names at most 1,000 recipients (`NotificationService.MAX_NAMED`; use a role). `sendNow()` on a large audience returns `Queued` with `total()` and `waiting()` (people still to write). Named people are staged in the database (any number); each page is one transaction and skips people already written (no duplicates after a stop); a person sending gets the record filled in as they may see it on every page; a page failing 5 times settles the notice Partly sent/Failed with `audience_not_reached`. A channel's **Sends per second** sends from its own lane per server, so it never holds the shared workers; the sweeper (15 s, and again when the queue empties) reads due deliveries in pages after the last one. Template placeholders must start with doc., data., recipient., event or link (`{{ name }}` is refused at save). A send is one transaction. Paced channels (Sends per second) have per-workspace lanes the sweep skips; each lane reads only its free room. Sweep every 60 s.
- `send()` is async after commit; `at(...)`/`after(...)` schedule; `sendNow()` only in jobs/scripts. Links: `DeskLinks.document/list/newDocument/page`; only site paths and http(s).
- Framework events: `SystemEvents.JOB_FAILED`, `SystemEvents.IMPORT_FINISHED`.

Docs: `docs/build/notifications.mdx`.

## Exception log

Server failures become `ExceptionLog` records, readable in Desk.

| Source | Recorded |
| --- | --- |
| `api` | Unexpected exceptions and 5xx. Validation, permission and not-found are not |
| `hook` | A failed async hook |
| `job` | A failed job |

Written asynchronously in their own transaction, so a rollback keeps them. Keys such as `password`, `token`, `secret`, `authorization` and `cookie` are masked at every depth, request headers included. Startup failures appear only in the server log.

Each entry records the root cause, where it failed (the first frame of your code, `Failed At`), and the caller: request id, client IP, user agent and server. A user who hits an unexpected error sees only a reference, which is the entry's request id; detail never reaches the screen.

**Repeats group.** The same fault (same source, title, exception, root cause, failing frame and request path, with ids and numbers ignored) seen again within `baobab.exception-log.repeat-window-seconds` (default 600) adds to `Occurrences` and moves `Last Seen` and the latest request id onto the existing entry instead of adding one. After the window passes, a new entry starts. `0` logs every occurrence.

```java
exceptionLogger.logException(
        "Customer sync failed",             // title
        "customer.sync",                    // source
        exception,
        Map.of("customer", customerNumber), // snapshot
        Map.of("operation", "nightly-sync"));
```

`com.baobab.core.service.BaobabExceptionLogger`. Use it for failures someone must act on, not for routine logging.

## Metrics

Published through Actuator, and copied every five minutes into **System Metric** records in Desk (`baobab.metrics.publish-enabled`, `baobab.metrics.publish-interval`). Values count from each server's start.

| Metric | Tags |
| --- | --- |
| `baobab.document.save`, `.get`, `.list`, `.delete` | `documentType` |
| `baobab.db.save`, `.get`, `.list` | `resource` |
| `baobab.hook.execution`, `baobab.hook.failure` | `resource`, `event`, `mode` |
| `baobab.db.morph` | `documentClass` |
| `baobab.audit.save` | `documentType` |

Only `health` and `info` are exposed by default. Add `metrics` to `management.endpoints.web.exposure.include` for authenticated callers, and never expose Actuator publicly. App metrics go through `Baobab.metrics()` or Micrometer. Step metadata carries `referenceType`, `referenceId` and `parentRun` when set. When a native step's code changes under the same version, it is re-pinned on start if no unfinished run uses it; otherwise that step is held back (logged, its runs wait) and the server still starts, so the runs can be stopped or reconciled (Desk, or `POST /api/automation/runs/{id}/reconcile`). Examples: `baobab-java-rpa-playwright` also ships `task-research` (a second bot via `WorkflowIdentity.named`, works on Task through the generic facade, triggered by a High priority Task, retries its read-only step, writes one comment per run); `baobab-apps/python-rpa-selenium/task-follow-up.json` is an external polling bot that comments on open High priority Tasks over REST. Both idle when Task is not installed.

## Shared resumable jobs and imports

All background jobs share a bounded worker pool (default short1/normal2/long1 per server). Tenant/owner
lanes rotate fairly within each queue; each lane runs one job at a time. Legacy methods still complete in one invocation.
`@BaobabJob(resumable=true)` methods return `JobContinuation.again(progress)` or `.done()`; they must bound
work per invocation and commit their own idempotent item/checkpoints. The job record carries progress and
optional small nextArguments. A database execution fence and claim tokens prevent simultaneous execution.
Only stale unlocked resumable work recovers (default 30 seconds); ordinary interrupted jobs become Failed.
No automatic retry of Failed jobs or exactly-once external effects. Never run global failInterruptedJobs at
server startup: another server may own the job. Worker slots consume fence connections plus item connections;
leave database pool capacity for HTTP requests. Poll default 1000 ms; finished chunks immediately redispatch.

Imports use those ordinary Background Job records (documentImports.process), restoring the submitter's
current persisted identity for business writes. Source staging streams CSV/XLSX into bounded batches; XLSX
shared strings spool to disk. Check/save chunks yield after 100 rows or ~250 ms; each record/checkpoint still
commits independently. Import pages link to jobs when permitted. There is no separate import scheduler.
See `docs/build/data-import.mdx` and `docs/build/background-work.mdx`.

## Shared job API and vocabulary

See `docs/build/background-work.mdx` for the overloads and examples. `enqueue(bean,method)`, the existing Map overload, and `enqueue(bean,method,args,JobOptions)` share the runner. JobOptions supplies a friendly label, record reference, workload preset or custom queue, and arbitrary positive Duration. Configure `baobab.jobs.queues=short:1,normal:2,long:1,reports:2` on submitters/consumers; defaults reserve short1/normal2/long1. `baobab.jobs.workers` only sets the default normal allocation. Unknown submission queues fail explicitly. Budgets accumulate across chunks, exclude queue wait, interrupt but never detach code. External calls need client timeouts.

Jobs accept no argument, Map, or JobContext. Return JobResult for small JSON, a document reference or File reference. Resumable jobs return JobContinuation and may set their result through JobContext. Context metadata commits on yield, so item checkpoints still belong in the app's transaction. Args/checkpoint/result each cap at64KiB. `find/result` are trusted Java APIs requiring permission/scopes at user-facing boundaries. `@BaobabJob` queue/label/timeoutMillis defaults apply to basic and scheduled submissions. The existing scheduler still owns repetition.

Reuse `BaobabConstants.JOB_STATUS_*` and `JobFields`; add fields there. `JobQueues` owns queue names/configuration; `JobMethods` shares handler resolution. Use Baobab exception families; `BaobabJobException.Reason` differentiates execution failures. Inject existing `BaobabJsonUtils` (bounded JSON/lossless snapshots); do not construct per-feature mappers.

## Operational read-only views

Background Job and Exception Log use manual refresh (no automatic API polling). Default schema views are
also read-only for server-managed execution/evidence records. Generic REST mutations are forbidden, while
`Baobab.reference()` is the running request's or job's reference to show people; `Baobab.trace(reference)` finds its
exceptions and activity. Do not make correlation ids of your own.
JobManager and BaobabExceptionLogger remain trusted Java submission APIs. Exception Log details bypass the
document cache because repeat aggregation updates storage directly. Original captured context and latest
repeat correlation differ; there is no individual-occurrence timeline. Structured snapshots/request data
share recursive secret masking, including nested collections.

System Metric also has a read-only manual-refresh workspace at `/desk/app/SystemMetric`, retaining default
document list/form access. Filter metric/instance/tags and sort count/timings/publication on the server;
summary pages select stored columns. Counts/timings are cumulative from the recorded server start, not
historical samples. Publication skips unchanged counts, so modified_at is not a heartbeat. Metric rows
may outlive a stopped instance. Do not infer health, percentiles or sums across unrelated series.

Evidence APIs default to fire-and-forget: AuditRecorder.record and BaobabExceptionLogger.log/logException (logAsync remains an alias). With Redis they go on the streams `baobab.audit` (after commit; ~100,000 kept; written once by group `audit-writer`) and `baobab.exceptions` (~20,000; group `exception-writer`), surviving a server stop; without Redis or if Redis refuses, the per-server queues below apply. Explicit recordSync/logSync return stored results and may block/fail. Audit schedules only after commit; exceptions are independent of rollback. Dedicated evidence pools default to2 workers/500 pending each (baobab.audit.* / baobab.exception-log.* workers and queue-capacity). Saturation is counted and safely logged, never caller-run. In-memory evidence is best effort.

Progress inside a long step: the job record's progress is saved only when a step yields. For progress people see as
it moves, call `Baobab.progress("job-key").shownTo(requester)` with `start`, `add`, `finish`; see the data-access skill.
