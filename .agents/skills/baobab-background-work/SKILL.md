---
name: baobab-background-work
description: Run work outside the request in Baobab and publish events. Use when adding async hooks, @BaobabJob background or scheduled jobs, JobManager, realtime notifications, WebSockets, metrics, or ExceptionLog entries, or when deciding whether work must survive a restart.
---

# Baobab background work and realtime

Automation Desk includes tenant-wide aggregates, explicit in-app/Python/external runtime kinds and authenticated worker heartbeats (online within 90s). `Context.attach_file` reuses normal private File upload with ordinary permissions and run/step evidence; `Context.log_exception` queues the existing best-effort asynchronous ExceptionLog pipeline. Evidence requires a live owned assignment and is hidden from viewers. Python Client `get_document/save_document` uses the normal lifecycle API; grants never bypass document/File permissions. The optional Browser Demo worker must outlive Desk and is controlled separately, not by closing its browser.

Opt-in automation lives under `com.baobab.core.automation`, with server routes and `baobab-rpa-sdk/`. Read `docs/build/automation.mdx` and `docs/reference/automation-verification.mdx`. It requires `baobab.automation.enabled=true` and the `experimental-1` header; it does not replace jobs. Application-ready starts bounded dispatch/recovery scanning unless `baobab.automation.dispatch-enabled=false`. Apps supply steps, resource providers, delivery destinations and optional UTC interval schedules. Sequenced checkpoints, bounded no-effect retries, durable delivery intents and native artifact/version guards are available. Desk is `/desk/automation`; roles are Automation Operator/Viewer (Developer/System Manager can operate). CLI `app create --rpa java|python|external` creates ordinary apps; Python gets a bundled SDK snapshot. H2 PostgreSQL-mode scenario tests are a dialect mock, not real PostgreSQL certification. The richer proposed v1 JSON remains a design, not the current protocol.

Pick by whether the work must survive a restart.

| | Async hook | Background job |
| --- | --- | --- |
| Trigger | A lifecycle event, after commit | `JobManager`, or a schedule |
| Stored | No, in memory, lost on stop | Yes, a `BackgroundJob` record |
| Runs as | The user who saved | The system, in the queuing tenant |
| Retries | None | None. A failed job stays `Failed` |
| Use for | Notifications, cache warming | Imports, reports, recalculation, sync |

Neither is an outbox. For guaranteed delivery, store the intent in a document in the same transaction and have a scheduled job send and mark it.

Failures appear in `ExceptionLog` with source `hook` or `job`.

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
- **Substantial**: up to 10 jobs run per poll per worker, so do not queue thousands of tiny ones.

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

In Desk, administrators can clear **Enabled** to pause, and edit **Schedule**. An edit survives restarts and releases. A job whose schedule still equals the code's default follows a new default. A method removed from code is switched off as `Not found in code`.

**A scheduled run always runs in the `default` tenant**, because scheduled jobs belong to the installation rather than a tenant. To work in another tenant, wrap the work in `TenantContext.runAs(TenantContext.system(tenantId), ...)`, once per tenant.

Built in:

| Job | Default | Does |
| --- | --- | --- |
| `exceptionLogRetention.purgeExpiredLogs` | `@daily` | Deletes entries older than `baobab.exceptions.retention-days` (14) |
| `backgroundJobCleanup.purgeFinishedJobs` | `0 30 2 * * *` | Deletes completed jobs after 7 days, failed after 30 |

## Job configuration

| Property | Default | Effect |
| --- | --- | --- |
| `baobab.jobs.poll-interval` | `5000` | Milliseconds between polls |
| `baobab.jobs.initial-delay` | `5000` | Before the first poll |
| `baobab.scheduler.tick-interval` | `30000` | Between checks for due jobs |
| `baobab.scheduling.enabled` | `true` | `false` stops the worker and scheduler on this server |
| `baobab.jobs.completed-retention-days` | `7` | |
| `baobab.jobs.failed-retention-days` | `30` | |
| `baobab.async.core-pool-size` | `5` | Threads for async hooks and log writes |
| `baobab.async.max-pool-size` | `20` | |
| `baobab.async.queue-capacity` | `500` | |

A full async pool runs work on the caller's thread rather than refusing it.

Several servers can share a database: each job and due run is claimed once, oldest first.

Limits:

- A `Running` job whose server stopped is marked `Failed` at next start. With several servers a restart marks **all** running jobs, even another server's, so give long jobs to one worker.
- A run missed while every server was down runs once, not once per missed time.
- Jobs do not start while an upgrade holds the maintenance gate.

## Realtime

Saving a document publishes nothing by itself. A hook or service publishes deliberately.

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

## Exception log

Server failures become `ExceptionLog` records, readable in Desk.

| Source | Recorded |
| --- | --- |
| `api` | Unexpected exceptions and 5xx. Validation, permission and not-found are not |
| `hook` | A failed async hook |
| `job` | A failed job |

Written asynchronously in their own transaction, so a rollback keeps them. Keys such as `password`, `token` and `secret` are masked. Startup failures appear only in the server log.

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

Published through Actuator, and copied each minute into **System Metric** records in Desk (`baobab.metrics.publish-enabled`, `baobab.metrics.publish-interval`). Values count from each server's start.

| Metric | Tags |
| --- | --- |
| `baobab.document.save`, `.get`, `.list`, `.delete` | `documentType` |
| `baobab.db.save`, `.get`, `.list` | `resource` |
| `baobab.hook.execution`, `baobab.hook.failure` | `resource`, `event`, `mode` |
| `baobab.db.morph` | `documentClass` |
| `baobab.audit.save` | `documentType` |

Only `health` and `info` are exposed by default. Add `metrics` to `management.endpoints.web.exposure.include` for authenticated callers, and never expose Actuator publicly. App metrics go through `Baobab.metrics()` or Micrometer.
