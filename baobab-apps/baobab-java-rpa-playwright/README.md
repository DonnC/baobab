# Java Playwright RPA

Optional native Baobab app. No Python service, no browser library in the framework,
no browser launched during setup. Only published synthetic credentials are used.

## Install and Run

From the Baobab clone, stop the stack, select the app and build:

```sh
baobab down
baobab setup --example java-rpa-playwright
```

Install the app's browser binaries explicitly (requires Maven/JDK on PATH):

```sh
mvn -f baobab-apps/baobab-java-rpa-playwright/pom.xml exec:java -Dexec.mainClass=com.microsoft.playwright.CLI -Dexec.args="install chromium"
```

Enable `baobab.automation.enabled=true` in host configuration and start Baobab.
In Desk Automation submit `java-rpa-playwright / 0.1.0`, a unique business key and:

```json
{"reviewSeconds":45,"simulateUncertain":false}
```

For GUI mode add JVM property `-Dbaobab.rpa.java-rpa-playwright.headless=false`.
Browser property `baobab.rpa.java-rpa-playwright.browser` accepts chromium, firefox or
webkit; install its matching binaries. Optional `.executable` is a custom binary path.
The fixed demo target is https://the-internet.herokuapp.com/login, not a real bank.

## Follow the Code

1. `automation/BotConfiguration.java`: immutable routes and named Spring beans.
2. `browser/BrowserProvider.java`: acquire, validate and release; no persisted handles.
3. `browser/BrowserSession.java`: thread-affine Playwright objects and public session ID.
4. `steps/LoginStep.java` and `InspectStep.java`: separate operations sharing one session.
5. `steps/ReviewStep.java`: releases browser, saves a checkpoint and waits durably.
6. `steps/RecoveryStep.java`: optional injected uncertainty, never blindly replayed.
7. `automation/DemoSchedule.java`: explicit opt-in hourly submission, SKIP/LATEST.

Pause at review; resume later even after restarting Baobab. The browser is intentionally
closed at that point, not serialized. With `simulateUncertain:true`, inspect checkpoint
evidence before reconciling `VERIFIED` with `{"externalWrites":false}`. This is synthetic
test evidence only, never a basis for reconciling real financial effects.

Keep step IDs versioned. Add reusable target operations in their own app services,
and depend on that app from other bots rather than copying browser code. Resource keys
represent exclusive target accounts; use a different key when the target account differs.

## Scheduled and Continuous Work

The optional schedule is off. Set Spring properties under `baobab.rpa.java-rpa-playwright`:
`schedule-enabled=true`, explicit `actor`, `tenant`, a stable `first-at` UTC instant and
`interval-seconds` (3600). Scheduled input contains only `scheduledAt`; the default demo
uncertainty is therefore enabled and needs manual reconciliation. Do not run this public-site
schedule unattended. Removing the bean disables scheduling; its cursor remains in the DB.

For production, use finite runs per business item. Keep ingestion/worker services running,
not an endless step. Use durable ingress keys and acknowledgements, bounded batches, waits
for EOD, explicit overlap/catch-up policy and cooperative control checks. Read the framework
automation guide for cron/timezones, process supervision, leases and recovery limitations.

## Tests

```sh
mvn -f baobab-apps/baobab-java-rpa-playwright/pom.xml test
mvn -f baobab-apps/baobab-java-rpa-playwright/pom.xml test -Dbaobab.liveBrowserTest=true
```

The live test opts into the public site and exercises the native engine with an isolated
H2 PostgreSQL-mode database, shared session and cleanup before a durable wait. It is not
PostgreSQL certification or a Desk/end-to-end deployment test. No live network access is
required by the ordinary unit tests. Production app releases package the Java dependency;
browser executables still require explicit installation on the worker host.

## SDK, Version and IDE

The app manifest owns the workflow version; `WorkflowIdentity` derives step IDs.
Do not edit code under a version with active pinned runs: drain old workers and
publish a new app version. Typed automation exceptions distinguish known no-effect
validation failures from uncertain external effects.

The root Maven `rpa-examples` profile activates when this source folder exists.
Reload the root Maven project in IntelliJ to import it; IDE discovery does not
install or enable the app. The independent Java SDK lives at `sdk/java/rpa` and
has no Spring or Baobab runtime dependency. A plain external Java project can use
the same step/resource contracts, `AutomationClient` and `Worker` without this app.
Generate one with `baobab rpa create --name my-bot --directory my-bot --language java`.

Other native apps inject `com.baobab.rpa.AutomationManager` to start, inspect,
pause, resume or stop a run and update its data with a revision fence at safe
boundaries. External programs use the matching Java/Python management clients.
Normal authorization and tenant isolation apply. Live sessions remain run-owned;
opaque `resourceKeyInput` account references allow separate credentials to run
concurrently while the same resolved target account stays exclusive.

## Working with the Task app

This app ships a second bot, `task-research`, that shows how a bot works with another app's documents without
depending on its code. It needs the Task app; without it, it is listed but never starts.

| What it shows | How |
| --- | --- |
| Several bots in one app | `WorkflowIdentity.forApp(...).named("task-research")` shares the app's version |
| Starting from a record | It declares `documents: Task`, so every Task form offers **Research a task** |
| Starting on its own | A document trigger starts it when a Task is saved with priority High |
| Another app's documents | `Baobab.get`, `Baobab.list` and `Baobab.create`, acting as the user the run is for |
| Safe retries | The read-only research step retries twice on a network error; the comment step never repeats a comment |

```bash
baobab app install baobab-apps/baobab-task
baobab app install baobab-apps/baobab-java-rpa-playwright
BAOBAB_AUTOMATION_ENABLED=true baobab up
```

Create a Task with priority High: within seconds the bot reads quotes for its subject on
https://quotes.toscrape.com (a practice site) and comments them on the Task. Open the Task's bot tab to see the run.
