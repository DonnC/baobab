---
name: baobab-background-work
description: Run work outside the request in Baobab, publish events and send notifications. Use when adding async hooks, @BaobabJob background or scheduled jobs, JobManager, notifications (system/Desk inbox, email, webhook, custom channels), realtime messages, WebSockets, metrics, or ExceptionLog entries, or when deciding whether work must survive a restart.
---

# Baobab background work and realtime

Bots (docs/build/automation.mdx, spec of record) are app code run as recorded runs. A bot is a Spring bean with `@BaobabBot(name, help, documents)` (documents: record types that get a Run now button) implementing `Bot.run(BotRun run)` (optional `onFailure`). Each workspace gets a **Bot** document per bot (code fields app, description, documents are rewritten from code; people set State On/Paused/Off, Run as, Runs at once, Pause after failures in a row, Browser, Headless). Each start makes a **Bot Run** (`BR-YYYYMMDD-######`) and each step a **Bot Run Step** (own document linked by `run`, not a child table); both are server-managed and read-only in Desk and generic REST. `BotRun`: `document(Type.class)`, `input()`, `step(name, action)` (runs once; the answer, up to 16 KB, is saved and returned on later visits; repeated names are told apart by occurrence), `step(name, check, action)` and `step(name, tries, check, action)` (after an interruption `check` says whether it went through; without one the run goes to Needs checking), `remember`/`recall`, `progress`, `attach(name, bytes|Path|InputStream)` (Files, folder `Bots/<bot>`, attached to the run; Path/stream are streamed, for large downloads), `result`, `waitFor(signal, limit)`, `start`/`startAndWait`/`startAll`/`waitForAll` (children; a wait is on one run id), `hold(target, time, reason)` (target: a bot or resource name), `resource(name)` (`BotResource` beans by name, opened per visit, closed when the run ends or parks), `needsPerson`, `fail`, `settings()` (browser, headless). `BaobabBotException.tryLater(reason[, after])` (1, 5, 15, 60 min back-off) and `.needsPerson(reason)`; any other exception fails the run. `Baobab.bots()` (`BaobabBots`): `start(bot[, record[, input]])`, `start(bot, BotStart.about(record).with(input).key(key))` (a key gives back the unfinished run with that key; starts from Java are trusted), `startEach`, `signal`, `get`, `pause`, `resume`, `stop`, `tryAgain`, `busy`, `hold`, `release`, `holds`. Off bot: run saved as Not started. Paused bot: runs queue. Auto-pause after N Failed/Needs checking in a row (Notification Rule on Bot State to alert). States: Queued, Running, Waiting, Paused, Needs checking, Failed, Done, Stopped, Not started. Each visit is a resumable `@BaobabJob` on queue `bots`; runs at once is a `Baobab.locks()` permit `bot.<name>`; the run lock is `bot-run.<id>`; holds are shared values per workspace; `BotWaker` (every 15 s, site-wide lock) wakes due parked runs; waits under 30 s stay in place, longer ones park, the longest is `baobab.bots.longest-wait` (30d). Runs act as the Bot's Run as user. REST: `POST /api/bots/{bot}/runs` (`input`, `reference_type`, `reference_name`, `key`; needs action `start` on Bot and read on the record) and `POST /api/bots/runs/{id}/commands` (`pause`, `resume`, `stop`, `try-again`, `signal` with `signal`, `data`; needs `operate` on BotRun). Read bots, runs and steps through `/api/document/Bot|BotRun|BotRunStep`; link fields (`bot`, `run`, `parent_run`) filter by the linked record's id. Desk: **Bots** in the sidebar opens the Bots home (`bots.page.json`, home id `BaobabAppHomes.BOTS`, route `/desk/bots`), Bot and Bot Run forms (Run now on the Bot form and the record tab; the Bot Run form has a Files tab (grid of named thumbnails that open the file); the record tab names each run's bot and file count; the Bot form hides the code field documents; Headless always shows, a blank Browser is the bot's default) with shipped scripts (Start, recent runs, steps, controls; manual refresh), and a record bot tab for types in `documents`. Hooks start bots with `context.became(Stage::isApproved)`. AI in a bot: `Baobab.ai().client()` (Spring AI; tokens count to the Run as user and workspace) with `.tools(obj)` of `@Tool` methods; Spring AI runs the loop. The demo's `ai-register-supplier` + `ai/PageTools` (look/fill/click): model sees visible fields, buttons and text only, secrets as `{{name}}` placeholders filled by the tool, invisible or wrong-kind elements refused, a move cap (refusals count), screenshot per move; the bot reads the result from the page and calls `needsPerson` if absent; keep the browser session in one step. Old sites: `RetiredAutomationTables` drops the previous engine's tables once.

A job receives `scheduled_job` and `scheduled_at` (the slot it is for) in its `Map` argument; key once-per-slot work by them. To start a bot on a schedule, call `Baobab.bots().start(...)` from such a job (see the bots paragraph at the top); there is no separate bot scheduler.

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

Only `health` and `info` are exposed by default. Add `metrics` to `management.endpoints.web.exposure.include` for authenticated callers, and never expose Actuator publicly. App metrics go through `Baobab.metrics()` or Micrometer.

## Shared resumable jobs and imports

All background jobs share a bounded worker pool (default short1/normal2/long1 per server). Tenant/lane
lanes rotate fairly within each queue; each lane runs one job at a time. The lane is the owner unless `JobOptions.lane(name)` sets one (independent work, e.g. one per record, runs side by side); idle lanes are forgotten every 10 minutes. Bot visits use a lane per run. Legacy methods still complete in one invocation.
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
