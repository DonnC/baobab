# Changelog

User-visible changes are recorded here. Entries under `Unreleased` are not a published release. The framework, Desk, the CLI and the SDKs share one version; apps keep their own.

## Unreleased

### Link pickers stay fast on very large tables
- A one- or two-letter picker search reads only the newest 10,000 records of the type (one bounded index read), since
  trigram indexes need three letters; a third letter searches everything as before. On a million-row PostgreSQL table
  a short search that matched nothing took 150-190 ms and grew with the table; it now takes under 10 ms whatever the
  size. The list query planner has a code-only `RECENT` filter for this.

### Windows for everyday development
- Files with secrets (site keys, first-time passwords, directory settings, backup staging, the embedded database and
  logs) are kept readable by the server's account only on Windows too, with an access list, through one helper:
  `BaobabFileAccess` (`createOwnerOnly`, `ownerOnly`, `othersCanRead`, `fixHint`). A key others can read is refused with
  the `chmod` or `icacls` command that fixes it.
- `baobab up` on Windows: Ctrl+C in the terminal leaves the server and the Desk dev server running, as on Linux and
  macOS. `baobab down` asks the server to stop through a request file and waits for a clean shutdown before ending it,
  and stops the Desk dev server's helper processes too (on every system).
- A Windows check in GitHub Actions, started by hand: build, the core and command tests, `baobab up`, a page,
  `baobab down`, and the site key's access list.

### Ticked rows in final-document lists; cancels held by child rows; bot progress in the top bar
- Lists of final documents have tick boxes; Submit drafts and Cancel submitted act on the ticked rows, or on every record
  the filters match when none is ticked. Other lists no longer show empty boxes.
- A record can't be cancelled while a submitted record's child rows link to it (an invoice line naming it), as well as
  its own Link fields. `BaobabDB.parentsOfRowsLinking` reads the parents in one query per child type.
- A bot run started from Desk or REST shows its `run.progress` in the starter's top bar, and closes it when the run ends.

### Currency, Percent and Duration fields; tidier form saves
- Three field types, in the form builder, Java, REST, lists, reports and printouts. **Currency** keeps an amount
  (`BigDecimal`, a decimal column) with its code: `options` is a code such as `USD`, or the field holding the code.
  **Percent** is a number shown with `%`. **Duration** keeps whole seconds (`Long`, `bigint`) and is typed and shown as
  `1d 2h 30m`; `BaobabDurations.parse` and `format` do the same in Java, and imports accept `1h 30m`.
  `BFieldType.isNumber()` and `keepsDecimals()` say which types hold numbers. The Task app's Task has a Time estimate
  and a Done percent, and Supplier Payment's amount is a USD Currency.
- Forms (vant-flow): editable tables have tick boxes with Remove for ticked rows (`frm.get_selected`,
  `frm.set_selected`, `frm.remove_rows`, events `<table>_select` and `<table>_remove_rows`); tabbed forms have
  `frm.go_to_tab`, `frm.set_tab_hidden`, `frm.current_tab` and tab events; `frm.prompt` names its buttons; a field can
  hide its label; `frm.add_custom_button(label, action, { group })` groups buttons in a dropdown, and past three the
  rest go under ⋯. Links in HTML fields can be clicked on read-only forms. Needs the next vant-flow release.
- Saving a document type changes only what changed: definition and form files are written in one style
  (`BaobabJsonUtils.toFileJson`), and generated classes import only the types they use, by simple name.

### Where a record stands, whatever its workflow calls its states
- `Baobab.stage(record)` (or `Baobab.stage(type, name)` for a record the caller may read) says where a record stands in
  the framework's words: `isDraft`, `isInReview`, `isReturned`, `isApproved`, `isRejected`, `isSubmitted`,
  `isCancelled`, `isAmendment`, `isFinished`, plus `stateName` for the workflow's own name. Approved and rejected come
  from each final state's outcome, never its name. It works for records with a workflow, final documents, both or
  neither, and costs no query in a hook.
- `HookContext.became(Stage::isApproved)` is true only on the save that moved the record there.
- REST `GET /api/workflow/{document}/{name}/stage`; web SDK `api.stage(document, name)`.

### Bots, rebuilt on Baobab's own parts
- A bot is a class in an ordinary app: `@BaobabBot(name, help, documents)` implementing `Bot`, found in any installed app. Each start makes a
  **Bot Run** document and each step a **Bot Run Step**; each workspace has a **Bot** record per bot, where people set
  On, Paused or Off, the user it runs as, how many runs at once, auto-pause after failures in a row, and an optional
  browser and headless setting for bots that drive one.
- `BotRun` gives steps that run once and resume after a restart (with an optional check for a step that stopped
  halfway, and tries), remembered values, progress, files, a result, waits for signals, starting other bots and
  waiting for their answer, holds on a bot or a resource by name, resources (a browser, a session) opened per visit, and
  `needsPerson`/`fail`. `BaobabBotException.tryLater` and `.needsPerson` park or stop a run; other exceptions fail it.
- `Baobab.bots()` starts, signals, pauses, resumes, stops, retries and holds from any code. A key keeps one unfinished
  run per key. Hooks start bots with `context.became(Stage::isApproved)`; schedules are Scheduled Jobs.
- A scheduled job's `Map` argument now carries `scheduled_at` (the slot it runs for) beside `scheduled_job`, to do
  once-per-slot work such as one bot run per slot.
- Visits are background jobs on the `bots` queue, runs at once are lock permits, holds are shared values and a waker
  wakes parked runs. Alerts are Notification Rules.
- REST: `POST /api/bots/{bot}/runs` (needs the `start` action on Bot) and `POST /api/bots/runs/{id}/commands`
  (`operate` on Bot Run). Bots, runs and steps are read through `/api/document`.
- Desk: **Bots** in the sidebar opens a Bots home (bots, runs, counts by state, runs that need someone), Bot and Bot Run forms with **Run now**, recent runs, steps and controls, and a bot tab
  with **Run now** on records of the types a bot names in `documents`. `baobab bot list | start | runs | run | control`; `@baobab/web` `bots`, `startBot`,
  `run`, `runs`, `runSteps`, `controlRun`.
- `baobab-apps/baobab-bots-demo`: a Playwright bot and a Selenium bot on a sample registry page, one starting the
  other and waiting for its answer. It is made like any app: `baobab app create`, then its Supplier Request document
  through the form builder's save, with the generated class and service the bots use. A third bot,
  `ai-register-supplier`, does the same registration from one sentence to the workspace's AI: `PageTools.work` runs
  the loop over three page tools (look, fill, click) that never show the model the password, and the bot reads the
  reference from the page. Its classes
  sit in `bot/`, `browser/`, `ai/`, `registry/` and `hooks/`. [Bots that use AI](docs/build/automation.mdx#bots-that-use-ai)
- `baobab app create` keeps the empty `document` and `service` folders with a `.gitkeep` instead of an empty
  `package-info.java`.
- Saving one of Baobab's own documents in contributor mode (`baobab.runtime.allow-core-document-authoring=true`)
  now writes its generated class into baobab-core, as saving an app's document does for the app. Bot, Bot Run and
  Bot Run Step were saved this way.
- A Bot Run shows the files its run kept on a Files tab, as a grid of named thumbnails that open the file in a new tab (clickable once
  Desk is on the next vant-flow release), and a record's bot tab names each run's bot and
  shows how many files it kept.
- `baobab app uninstall` removes the app's bots: their Bot records, runs, steps and run files, and other bots' runs
  about the app's records (a child run elsewhere keeps its record and loses the link to its removed parent).
- **Breaking:** the experimental automation engine is removed: `baobab.automation.*`, `AutomationManager`,
  `AutomationClient`, workers, triggers, ingress adapters, the Java and Python RPA SDKs (`baobab-rpa-sdk` is no
  longer published), the `/api/automation` endpoints, the Automation page, the Automation Run and Automation Bot
  documents and the old example apps. Their tables are dropped once on start. Rewrite bots as `@BaobabBot` classes.

### Bots at volume and after a crash

- Runs of bots now go side by side. Before, every bot visit shared one fairness slot in the job queue, so only one run
  on the whole site ran at a time, whatever **Runs at once** said. Each run now has its own lane.
- Background jobs can name a lane with `JobOptions.lane(...)`, so independent work from one owner runs side by side.
  Idle lanes are forgotten every ten minutes.
- A run left Running by a server that stopped mid-visit is picked up again within about a minute, instead of staying
  Running for up to two hours with Stop and Try again refused. Visits renew their hold while they run.
- Pausing a waiting or queued run works; it failed with an error.
- Stopping a run stops the runs it started that haven't finished.
- `BaobabPermit.renew()` keeps a permit for longer work.
- A `WORKFLOW_TRANSITIONED` hook gets the record after the move, with the one before it as the old record, so
  `Baobab.stage(record)` and `context.became(Stage::isApproved)` answer for the new state. Before, they saw the old one.

### Files from code: open and fetch

- `Baobab.files().open(fileId)` reads a stored file's content from Java, with the same read check as Desk.
- `Baobab.files().fetch(url, options)` downloads a file from another system into the store, streamed, any size
  unless the caller sets a limit. It accepts http and https only, refuses private-network addresses unless allowed,
  and checks each redirect again. It stores with the same folder, visibility and attach options as `store`.
- `BaobabAddresses` checks whether an address is on a private network, for an app's own outgoing calls.
- A bot run keeps large files with `run.attach(name, Path)` or `run.attach(name, InputStream)`, streamed.

### Backups, Usage and pausing jobs
- **Backups** is a read-only document (Logs → Backups): every backup kept at the destination, including those the
  command line made, and any queued, running or failed, newest first, with size, uploaded files, who made it, whether
  it is encrypted and which earlier backups it needs. It reads the destination each time, pages like any list, and is
  for System Managers of the main workspace. System Settings → Backups keeps the settings, when the next backup runs
  and **Back up now**, with a link to the list instead of a table that grew with the site.
- **Usage** moved out of System Settings to its own page, Logs → Usage, a core web page.
- Web page scripts have `baobab.get(path, params)`: any Baobab `GET` under `/api/`, with the person's own rights. It
  lets read-only report pages use existing endpoints instead of new ones.
- Scheduled Jobs have **Pause** and **Resume** buttons; they switch **Enabled** and save.
- **About Baobab**: the foot of Desk's sidebar shows the framework version beside the connection dot; clicking it shows
  the version, the workspace, the apps you can open with their versions, and links to the documentation and source.
  `GET /api/system/status` now includes `version`.
- The **App keys in Redis** button and its endpoint (`GET /api/system/redis/{app}/keys`) are gone from System Settings.
  Code still lists an app's own keys with `Baobab.redis(app).keys(limit)`.

### Leaner definition files
- A `.bresource.json` file keeps only what was chosen. Baobab always names the table `tab` and the document name, so
  `table_name` is left out. No definition may choose another table, whether it comes from a file, the form builder or
  Java; one that tries is refused at load. `resource_label` defaults to the name in words.
  Switches that are off, empty values and the core and read-only flags Baobab works out are no longer written. The
  form builder writes files this way, and the shipped files were trimmed; each reads back as the same definition.
- The form builder no longer takes a table name from the form, so no one can point a document at another table.
- A document type is named from what people call it, by the framework rather than by Desk: "Supplier payment" becomes
  `SupplierPayment`, with "Supplier payment" as its label, through Desk, REST authoring or
  `BResourceDefinition.nameFor`. A document type cannot be renamed: a design that names another type, a definition
  file whose name differs from its `resource_name`, and an app update that is missing an installed type are refused.
- Framework, app and test code, and generated document classes, use imports instead of full class names.
- The Task portal's overview counts through `Baobab.query`-style queries, so each number follows the reader's
  permissions, record limits and hidden fields.

## 0.4.0 - 2026-12-31

### Integration requests
- A new **Integration Request** record keeps one call to or from another system: service, action, direction, status,
  the other system's id, endpoint, the record it was about, a parent request, and the request, response and error.
  Saving one does nothing else: no sending, waiting or retries. Bodies are capped at 256 KB and endpoint query strings
  are dropped.
- Java: `Baobab.integrationRequests()` with `save`, `update`, `get`, `byExternalId` and `find` (cursor pages, newest
  first). REST: `/api/integration-requests` under the caller's permissions. Desk lists them under **Logs**, read-only.

### Final documents: submit, cancel and amend
- A document type can be marked submittable (`"submittable": true`). Its records are drafts until submitted, then
  final: they can't change or be deleted. A wrong one is cancelled with a reason and amended into a new draft copy
  named `NAME-1`, `NAME-2`, which points back to it and is fully editable.
- Submit, cancel and amend are role actions. Hooks `BEFORE_SUBMIT`, `ON_SUBMIT`, `BEFORE_CANCEL`, `ON_CANCEL` and
  `ON_AMEND` run in the step's transaction, and `BaobabDocumentListener` has matching methods.
- Java `Baobab.documents(type).submit / cancel / amend`, and `submitAll` / `cancelAll` over filters as background
  batches. REST `POST /api/document/{type}/{name}/submit|cancel|amend` and `/api/document/{type}/submit-all|cancel-all`.
- Links refuse cancelled records, and a record can't be cancelled while submitted records link to it.
- A workflow's approved final state can submit the record with `"submits": true`.
- Desk: Submit beside Save, Cancel with a reason, Amend, notes on submitted and cancelled records, a list menu to
  submit or cancel what the filters match, and one form-builder switch. Cancelled printouts say CANCELLED on every page.
- The assistant can submit, cancel and amend with a confirmation card.
- Task: timesheets are final documents. The approval workflow submits them, project leads may cancel and amend, and
  project progress counts approved hours and leaves out cancelled timesheets.

### Permission changes under load
- Many Role, Role Permission or User saves at once no longer slow each other down: the shared permission counter is
  updated off the request, and a burst sends the other servers a few messages instead of one per save.

### Frequent and Most used
- The sidebar has a **Frequent** group with the five document types each person opens most, once they have opened
  two. The other groups never move.
- Homes have a **Most used** block (`MostUsed`): each person's own most-opened types, only the app's own on an app's
  home. Desk's first page ships with one. Neither adds a request.

### Seen by, number codes, export progress
- A record whose document type has **Track Views** says on its Activity tab how many people opened it this week.
  `Baobab.usage().seenThisWeek(type, name)` and `GET /api/usage/seen/{type}/{name}` give the number.
- `Baobab.ephemeral(name).issueCode(subject)` and `checkCode(subject, code)` make six-digit codes that work once;
  only their hash is kept and five wrong tries remove them.
- List exports and Query reports count their rows first, so the top bar shows how far an export has got.
- **Back up now** shows the backup's steps in the top bar of the person who pressed it.
- `Baobab.redis(app).keys(limit)` lists an app's own Redis keys with their type and time left, never their values;
  The Task app shows direct Redis
  with who last worked on each project.

### Audit and exception logs survive a server stopping
- With Redis, audit events and exception logs go on streams (`baobab.audit`, `baobab.exceptions`) and whichever
  server is free writes them. They are no longer lost when a server stops or its queue of 500 fills; an event read
  twice is written once. Without Redis, the per-server queues work as before.

### Several servers stay in step
- A workflow published, turned off or changed on one server is read again by every server at once (before, the
  others kept the old one until they restarted). Each server also reads its workflows again every 5 minutes.
- The Organization app's people and settings change on every server at once rather than within a minute.
- Each person's limit of two report pages loading at once now counts across all servers, not per server.
- `Baobab.locks().tryPermit(name, atMost, lease)`: at most so many at once across every server, also `perUser()`.
- `Baobab.siteEvents().publishAfterCommit(topic, data)` sends a message once the change commits.

### Cache counts and what people use
- Each server counts how often every shared cache is found; System Settings → Servers → Shared caches shows the totals
  of all servers, and **Clear a cache** empties one name everywhere (`Baobab.servers().caches()`, `clearCache(name)`,
  `GET /api/system/caches`, `POST /api/system/caches/{name}/clear`).
- `Baobab.usage()` counts people who signed in (today, 7 and 30 days) and the document types opened most, for the
  workspace and for each person. System Settings has a Usage tab, and the top-bar search lists your most-used types
  first (`GET /api/usage`, `GET /api/usage/mine`, `POST /api/usage/opened/{type}`).

### Redis beside the database: shared caches, locks and site events
- **A site runs with Redis beside PostgreSQL.** Servers share short-lived values through it. Set `BAOBAB_REDIS_URL`
  (default `redis://127.0.0.1:6379`, `rediss://` for TLS); `BAOBAB_REDIS_KEY_PREFIX` lets several sites share one Redis.
  **Breaking:** a server set to use Redis (the default) does not start without it, and says how to fix it.
  `BAOBAB_REDIS_ENABLED=false` keeps these parts in that server's memory, for one local server only. `baobab up`
  does that by itself when no Redis answers, and Docker Compose now starts Redis (append-only file on its own volume). `/actuator/health` includes Redis.
- **`Baobab.cache(name)`**: a cache every server shares, kept apart by workspace (`perUser()`, `siteWide()`). A missing
  value is computed once for the whole site while other callers wait for it. Values are JSON with a required expiry;
  values over `BAOBAB_REDIS_MAX_VALUE_SIZE` (1 MB) are not kept and expiries over `BAOBAB_REDIS_MAX_TTL` (7 days) are
  shortened.
- **`Baobab.locks()`**: locks across servers with a lease: `tryAcquire`, `acquire` (waits), `withLock` (renews while
  the work runs) and `once` (at most once per period on any server).
- **`Baobab.siteEvents()`**: short messages every server receives at once (`publish`, `publishSiteWide`, `subscribe`,
  `@BaobabOnSiteEvent` on bean methods). Ids, not data, at most 16 KB; handlers run on virtual threads as the
  framework in the sending workspace.
- **Changes show on every server at once.** Dropping a cached record, form definition or script on one server drops
  it on all of them, so another server no longer shows an old copy for up to five minutes.
- **Live hints reach people on every server**, not only those connected to the server that made the change.
- **Sign-in sessions live in Redis**, indexed by person, so ending someone's sessions still ends them on every server,
  and the database no longer takes a session write on every request. Without Redis they stay in the database. Moving to
  Redis signs everyone out once. No Redis settings are changed (managed Redis services refuse `CONFIG`).
- **The Task app uses the new shared parts**: project progress is cached for every reader and dropped through a stream
  and coalesce when tasks or hours change; `GET /api/task/portal/team` gives tasks finished per person this month and
  people working today and this week; the portal overview is cached per person until anything changes.
- **`@BaobabCached`** keeps a bean method's result in the shared cache, run once per key for the whole site, per
  workspace, person or site; `Baobab.cache(name).get(...)` also reads generic types such as `List<Rate>`.
- **`Baobab.redis(app)`** runs Redis commands and Lua scripts in an app's own key space, per workspace, for what the
  shared parts do not cover. Commands that could reach other keys are refused.
- **`Baobab.ephemeral(name)`** keeps short-lived values every server shares: one-time tokens (`issue`, `take`, used up
  in one step), confirmation codes and drafts. Password reset links now use it: a link works once even when two
  requests arrive with it together, and only the newest link of a person works. The `baobab_password_reset` table is
  dropped.
- **`Baobab.rankings(name)`** keeps a top list every server shares (`add`, `top(10)`), and **`Baobab.uniques(name)`**
  counts different things per day in the workspace's time zone (`count()`, `countLastDays(7)`), in a fixed 12 KB a day.
- **`Baobab.coalesce(name)`** folds a burst of the same work into at most one run per window across every server,
  plus one at the window's end, so the last change is never missed.
- **`Baobab.streams()`**: events kept in order on Redis, so none are lost when no server listens. Each group of
  handlers (`@BaobabOnStream(stream, group)`) gets every event once, shared among its servers, in the event's
  workspace; a failing event is retried and after five tries set aside in `<name>.dead`. History reads back with
  `read(after, count)`.
- **Desk shows who else has a record open.** Their avatars sit beside the record's title, on any server; a dot and a
  small triangle show who has unsaved changes too. `Baobab.presence()` (`here`, `leave`, `who`) and
  `PUT|DELETE /api/presence/{type}/{name}` give apps and portals the same, only for people who may read the record.
- **Several servers check each other**: each server reports itself through Redis, and System Settings → **Servers**
  lists them with what is wrong between them: different site keys, a files folder one server cannot see, no server
  running background jobs, versions that differ. A server whose site key is not the running servers' refuses to start.
  `Baobab.servers()` and `GET /api/system/servers` give the same. `BAOBAB_REDIS_URL` takes Redis Sentinel addresses.
- **Running work in Desk's top bar**: imports and report and list exports report live progress, and Desk lists the
  running work with a bar for each. The import page moves as each slice finishes instead of asking every two seconds.
  `BaobabProgress.at(done, total, message)` sets where work stands in one step.
- **`Baobab.progress(key)`**: live progress of long work, kept where every server can read it and sent to its owner
  over WebSocket (`/user/queue/progress`) as it moves, thinned out so a loop can report every row.
  `GET /api/progress/{key}` reads it back for its owner or a System Manager; the web SDK has `getProgress(key)`.
- **`Baobab.counters()`**: counters every server adds to at once, kept apart by workspace (`add`, `get`, `getAll`,
  `reset`, `keptFor`, `siteWide`, `inWorkspace`). `recordChanges(type)` moves on after each committed save or delete of
  a type, for cache keys that last exactly until records change.
- **Home numbers and the My approvals badge are fresh at once.** A home number is no longer up to a minute old after a
  save: it is counted again after each change of its type, on every server. The badge is cached per person and counted
  again after each workflow change. Delegation changes now reach every server at once too.
- **Retries no longer create duplicates.** Send `Idempotency-Key` with any REST change: a repeat by the same person
  gets the first answer (`Idempotency-Replayed: true`) instead of a second record, on any server, for
  `baobab.api.idempotency-hours` (24). A key reused for another request is 422 (`BB-35`); a repeat while the first
  runs is 409 (`BB-36`). `Baobab.idempotent(name, ttl).run(key, Type.class, work)` does the same for work in Java,
  and the web SDK's new `createDocument(type, data, { idempotencyKey })` sends the header.
  [Retrying safely](docs/build/document-api.mdx#retrying-safely)
- **Rate limits for apps, counted on every server.** `Baobab.limits().rate(name, max, window)` (a sliding window)
  and `.attempts(name, max, window)` (a lockout from the first try) count in Redis, so ten servers do not mean ten
  times the allowance. `@BaobabRateLimit` limits a REST method or document method per person, workspace or address;
  answers carry `RateLimit-Limit`, `RateLimit-Remaining` and `RateLimit-Reset`, and a refusal is 429 (new code
  `BB-19`) with `Retry-After`. [Rate limits](docs/build/shared-caches-and-locks.mdx#rate-limits)
- **Sign-in limits, heavy requests and notification sends count across servers.** They used to count on each server
  (heavy requests, notification sends) or in a locked database table on every sign-in (wrong passwords). They now use
  the same limits, in Redis; the old `baobab_auth_rate_limits` table is dropped, and the unused
  `baobab.security.login-rate-limit.storage` setting is gone.
- **Changes apply on every server at once.** With Redis, a permission change, jobs added, an app turned off or on,
  saved System Settings and a rotated site key reach the other servers as [site events](docs/build/shared-caches-and-locks.mdx)
  instead of waiting for their next check (up to 5, 30 or 60 seconds). The checks stay underneath, for a server that
  missed a message. Jobs added in bulk send one message per 100 milliseconds per server, not one per job.
- **`.baobab/local.properties`**: this computer's own server settings for `baobab up` (git ignores it), such as a
  local Redis address, so every terminal starts the server the same way. `up` warns when others can read it.
- `BaobabJsonUtils.tryFromJson` reads JSON that may not fit its type, without logging.
- The framework's own caches stay in each server's memory (`spring.cache.type: caffeine`) until they move onto Redis
  with a local tier; Spring Boot no longer swaps them for Redis by itself when a Redis connection exists.
- On H2, the notification sweep reads each channel's settings properly instead of logging an error for every channel
  on every pass.
- Docs: [Shared caches and locks](docs/build/shared-caches-and-locks.mdx).

### Fixes from the persona reports
- Deep pages of a list ordered by a field read only what they show: the next page starts at the cursor through the
  field's index, and empty values, which sort last, are read once the others run out. On PostgreSQL with 20,000
  rows, page 195 went from filtering 19,499 rows (3.7 ms) to none (0.4 ms). The cursor format is unchanged.
- My approvals no longer fails when an approver may not read a record the request links to: that one value is left
  out and the request still shows.
- In the portal SDK, a sign-in that answers after a sign-out or a newer sign-in ends the session the server made for
  it, with its own token, instead of leaving it valid until it expires.
- `JobWorker.workers(queue)`, `activeWorkers(queue)` and `workerLimit()` report a queue's workers and how many are
  busy. The import performance test compares the import queue with its own count, and reports the database version it
  ran on.

### Backups for large databases and file stores
- **Automatic backups.** A running server backs the site up every day as a background job on the long queue,
  set in **System Settings → Backups** (main workspace): on by default at 01:00 in the site's time zone,
  uploaded files included, kept 30 days and at least 3. Old backups go after each backup, never one a kept
  backup needs; when room runs short the oldest removable go first. **Back up now** needs a System Manager
  who confirmed their identity. Each day is claimed once, so one server of a site makes it. Failures notify
  System Managers (`baobab.backup`) and are audited. `Baobab.backups()`, `GET /api/system/backups` and
  `POST /api/system/backups/run`.
- Where backups go stays in server configuration: `baobab.backup.folder`, `baobab.backup.passphrase` and
  `baobab.backup.destination`, which names an app's `BaobabBackupDestination` bean to store backups
  elsewhere, such as object storage. `baobab.backup.enabled=false` turns them off on a server.
- A backup is one `baobab-<time>.tar.zst` file with its manifest beside it, written as `.partial` and renamed
  when complete, after checking there is room. The database is whole in every backup; uploaded files are held
  only when new or changed since the previous backup, and every file again once a week
  (`baobab.backup.full-every-days`) or with `baobab backup --full`. A restore reads each file from the backup
  that holds it and refuses clearly when one it needs is missing.
- An encrypted backup encrypts everything but its manifest, uploaded file names included.
- PostgreSQL is dumped in up to 8 parallel jobs while Baobab runs. A restore loads into a new database beside
  the current one, in parallel, then swaps the names in one step and keeps the old database; a role that may
  not create databases restores in place in one transaction. A restore refuses while other connections are
  open.
- The PostgreSQL tools come from PATH when they match the server, else from the matching `postgres` image in
  Docker, so a database in Docker or OrbStack needs nothing installed.
- `baobab upgrade --no-backup` skips the backup before an upgrade when the database has its own, such as
  point-in-time recovery. The docs say when to add continuous WAL archiving.
- Backups from earlier versions (single `.zip` files) are no longer read: restore them with the version that
  made them.

### System Settings
- **System Settings** has tabs for Regional, Security, Files and Housekeeping. Every field may stay empty
  to keep the server's setting, and a workspace can only make the server's limits stricter.
- Regional: the time zone sets what today is for `@today`, Today defaults, report schedules, deadlines, printouts and
  the assistant. The date, time and number formats and the currency's decimals apply to Desk lists, printouts and messages.
- Security: shorter sessions, longer passwords and fewer wrong passwords per workspace, next to Confirmation lasts,
  and Maintenance, which pauses changes for everyone but System Managers (`423`, code `MAINTENANCE`).
- Files: a smaller upload limit, blocked file types (programs such as .exe and .msi by default; web pages can be added), and photo locations removed on upload.
- Housekeeping: the days exception logs, jobs, report files, read notifications and ended announcements are kept. Read notifications are now
  cleaned up nightly after 90 days (`BAOBAB_NOTIFICATIONS_READ_RETENTION_DAYS`).
- `Baobab.settings()` in Java and `GET /api/system/settings` for screens.

### Workflows
- **Test route** is gone from the workflow form and builder, with `POST /api/workflow/editor/try` and `/editor/{name}/try`. The path a record would take through a published workflow is still `Baobab.workflow().preview(...)` and `POST /api/workflow/{type}/preview`, which the assistant uses.
- A record under a workflow opens with its **Approval** panel already open, not only when it waits for you.
- The builder shows every detail of a workflow saved as JSON, such as a copy of a shipped one, and a JSON draft can be built there; saving keeps it guided.

### Activity panel
- A record's field changes from one save show as one card, a row per field with the old value struck through beside the new one. Dates and times read in local time, check boxes as Yes or No, and rich text as its words. The open tab now uses the panel's full height.

### Dates and times
- A date and time without a zone, as a form's date-and-time picker sends it (`2027-01-01T17:42`), is read in the workspace's time zone (System Settings → Regional) instead of being refused.

### Announcements
- **Announcement** (Notifications in Desk) sends a notice to everyone, roles or people that shows as a banner at the top
- A new Announcement starts for everyone, shown for a week; both can be changed before it is sent. The API applies the same defaults.
  of Desk until they close it or it ends. It stays in their notifications, and the list of Announcements is the history.
  A sent one cannot be edited; Withdraw stops it for everyone. It can use a notification template.
- Any notification can be a banner from code: `.banner(Duration)` on the builder. `Recipient.everyone()` reaches every
  enabled user, written a page at a time.
- Desk shows the newest three banners, warnings first, and a count that opens the person's Announcements page.
- Ended banners are deleted 14 days later (`BAOBAB_NOTIFICATIONS_BANNER_RETENTION_DAYS`, or System Settings → Housekeeping).
- An announcement can be a **pop-up** instead: a window over Desk the next time each person opens it, with Close and
  Remind me later (until their next sign-in, or 4 hours). **Needs acknowledgement** makes them confirm with "I've read
  this"; the announcement counts confirmations and each is kept in the audit trail. One button can open a Desk page.
- From code: `.dialog(Duration)`, `.acknowledge()` and `.action(label, link)` on the notification builder. REST
  `GET /api/notifications/dialogs`, `POST /api/notifications/inbox/{name}/remind-later` and `.../acknowledge`; the web
  SDK has `dialogs()`, `remindLater()` and `acknowledgeNotification()`.
- `BbDialog` takes `[closable]="false"` for a window that needs an answer.
- The Task app sends a pop-up with an Open project button to everyone with a task on a project when it is activated.




### Confirming it is you; approved form scripts
- Turning an app off or on, rotating or retiring the site key, and trusting or applying directory sign-in settings now ask
  the person to confirm who they are on Baobab's own confirmation page, instead of a password typed into the screen
  that asked. A form script on that screen can no longer read it. The confirmation lasts the minutes set in the new
  **System Settings** (1 to 15, default 5) and is known only to the server. These endpoints no longer take a
  `password` in the body: a request without a recent confirmation gets `BB-17` (`CONFIRM_FIRST`).
- Apps use the same check: `Baobab.requireConfirmed()`, `GET`/`POST /api/auth/confirm`, Desk opens the page by itself,
  and portals use `error.needsConfirmation` and `api.confirmIdentity()` from `@baobab/web`.
- `frm.prompt` refuses Password fields in Desk (vant-flow's `VF_PROMPT_PASSWORDS`).
- In production, Desk runs a form script's approved code. The shipped **Client Script Approval** workflow sends each
  change to a System Manager, and the writer cannot approve their own change. Scripts shipped by apps and scripts saved
  earlier keep running as before. System Managers hear of every script change and delete in the bell.
- Workflows take `"revisable": true`: **Revise** sends an approved record back for a new approval while its approved
  version stays in the journey. `WORKFLOW_TRANSITIONED` metadata gains `workflow_outcome`.
- Saving a form script now also refreshes the form description Desk loads, which could stay stale for five minutes.

### Locking a record
- `Baobab.lock(type, name)` holds one record until its transaction ends, so a rule that reads then writes, such as a stock count or a balance, isn't broken by two requests at once; other records go on. `Baobab.transaction(work)` runs work in one transaction. The lock writes the SQL for the running database, so apps don't hand-write table names that PostgreSQL needs quoted. Java only: a lock lasts one transaction.
- A query asks an app's record scope once per linked document type, however many links reach it (a transfer's From and To branch).

### Either-or filters; Organization Query reports
- List, report and REST filters take `["any of", [[...], [...]]]`, which holds when at least one of its conditions does (up to 20).
- The Organization app's People per unit and Acting and temporary assignments are Query reports, open in the report builder; Who reports to whom and Units without a head stay Java app reports, as the example of an app supplying a report.
- The report builder keeps everything a saved query holds: **Count different** totals, the `empty or >` and `under` comparisons, `@today` dates, and "any of" conditions (shown as a note, written back unchanged).

### Connected Apps limited to some documents

- **Only These Documents** on a Connected App limits its tokens to those document types, whoever they act as: what
  they may do with them is still the person's or service user's rights. Unknown types are refused when saving.
### Assistant privacy and usage

- A reply that repeats the assistant's instructions is stopped before it reaches the browser: the stream holds back
  its last 400 characters, instead of replacing what was already shown.
- The chat says where questions go (an outside AI service or a model on the organization's network), lists the
  document types allowed for the chat with a way to take each back, and shows what the last answer used.
- Each model step keeps its provider, model, the model that answered, and input, output and cached tokens; a step
  stopped after it was sent keeps its estimated size.
- A chat reads its newest 200 messages, with **Show earlier messages** for the rest, instead of up to 2,000 on every
  question; monthly usage per person is added up by the database instead of read message by message.
### Assistant tools say what they read, and agents name their tools

- An app's assistant tool is treated as reading records unless it is marked `@BaobabAiNoRecords` (or its
  `BaobabAiTool.approval` says otherwise), so forgetting `@BaobabAiReadsRecords` no longer skips the question and the
  audit. App tool results are always checked for text that reads like instructions.
- An agent uses only the tools its `tools()` names; a tool added later by Baobab or an app never widens it. Baobab's own
  assistant still offers every tool. `GET /api/ai/agents/{agent}/tools` lists what an agent can use for the person asking.
- The assistant docs say what the Desk chat, `Baobab.ai().client()` and MCP each guarantee, and that work set off after
  an assistant's save (hooks, notifications, workflows) runs as for any save.
### Codex persona launch policy

- Persona runs have explicit model/reasoning allocations, small initial contexts and a bounded targeted-escalation policy.
  Claude Code model settings remain separate.




### Apps by name, and extending apps

- `baobab app install task` or `task@0.1.0` installs from an app catalog: `--catalog URL_OR_FILE`, `BAOBAB_APP_CATALOG`,
  or Baobab's `catalog/apps.json`. A version comes from a git tag (and a folder, for repositories holding several apps)
  or from a zip whose SHA-256 must match. `baobab app list --catalog` lists them.
- The documentation shows how one app extends another (custom fields, hooks, every-type hooks and Java extension
  points) and how to name, version and publish an app.
### Security monitoring from apps

- Apps watch sign-ins: each outcome (succeeded, failed with its reason, locked, signed out, sessions ended) is published
  as a `BaobabSignInEvent`, off the request and bounded, never with a secret.
- `@BaobabHook(resource = "*")` watches every document type, after save or delete, asynchronously after commit; what it
  saves does not call it again.
- `Baobab.securityPosture()` and `GET /api/system/security/posture` give main-workspace System Managers how the site is
  protected: password minimum, sign-in limits, session lifetime, development sign-in, directory sign-in and LDAPS, site
  key rotation, System Manager and API secret counts.
### Printing: another record by name, amounts in words

- Print templates read a record that no Link reaches by its exact name or id: `${record("Task", raw.task_ref).status}`.
  It reads as the person printing, formatted as a printout prints, without passwords or tables, at most 20 per printout.
- `${amountInWords(raw.total, "USD")}` writes amounts in words for invoices, receipts and cheques; apps use
  `BaobabAmountWords` from Java.
### Tester persona assessments

- The eleven tester personas share evidence and reporting rules for individual runs, with explicit blocked and untested
  coverage, ordinary-user journeys, timestamped reports and cleanup limited to resources they created.
- Their scenarios now include business-data reconciliation, unsaved-input recovery, session/request races and bounded
  failure recovery. Repeated findings retain evidence links, and database cost estimates distinguish resource use from billing.

### Turning apps off

- An installed app can be turned off and on again without uninstalling it: `baobab app disable` and `enable`, **Turn off**
  and **Turn on** on its Installed App form for System Managers of the main workspace (password asked), `Baobab.apps()`
  and `POST /api/system/apps/{app}/disable|enable`. Nothing is deleted and nothing restarts: at once its screens, document
  types, REST, portals, reports, jobs, schedules, hooks and assistant tools are closed to everyone until it is turned on
  again (within 30 seconds on other servers of a site, and after `baobab app disable`). Refused while another app that is on needs it; each
  change is recorded with who made it.

### Fixes
- Desk and portals built for production are styled again behind Desk's security policy: the build loaded its stylesheet as print-only and switched it on with an inline script the policy blocks. Production builds now link the stylesheet normally, and `baobab portal create` sets new portals up the same way.
- Saving a new record no longer asks "Leave without saving?" as the form opens the saved record.
- A database that already held the same notice twice for a person now gets its one-notice-per-person index: the extra copies are removed once, before the index is built, instead of the build failing at every start.
- The REST notification example shows outside addresses as `{"kind": "email", ...}`; a plain string is a workspace person.

- `baobab app list` shows a turned-off app as off again; it showed every installed app as on.
- An app report's form no longer shows an empty Definition section; its columns and filters come from the app's code.
- Printing a project's brief again replaces the earlier copy instead of adding another. `Baobab.files()` stores with
  `Options...attachTo(type, name).replacing()` to replace the file of the same name on that record.
- Task's and Organization's app homes list their reports; a report in a home's list opens to its results.

- Loading a record into its Java class now keeps columns the class has no property for, such as a field added after
  the class was generated. Before, they were dropped, so a document method that loaded and saved the record, like
  Task's Activate, emptied them.
- On a form with a workflow, the Approval section holding the state field is hidden; the banner and buttons above the
  form show the state. The form builder still shows the section, locked.
- Desk's Files screen is a real file browser. Before, it built its folders from the 20 files the list happened to load,
  and every file sat in the top folder because the folder never reached the browser. Now each folder is read from the
  server, with its subfolders and its files a page at a time, searchable and sorted by date or name; the folder tree
  opens level by level. Files stored by the framework show System as their owner.
- `Baobab.files().folder(path, browse)` and `GET /api/core/files/folder` read one folder, limited to files the caller
  may read. The File form now shows a file's folder, type, size and original name; where it is stored stays on the
  server.
- The print builder no longer shows an empty page for a layout written as an HTML template. A new **HTML** block holds
  template code, printed with the same rules as a layout's Body, and such a layout opens as one HTML block holding its
  template, to change or to add blocks around.
- The Organization app ships four reports (People per unit, Units without a head, Acting and temporary assignments,
  Who reports to whom) as Java report sources using its own directory, and two printouts: an Assignment letter and a
  Unit profile design.

### A part in one record, and checks on one record

- A document can declare **relations** in `baobab/relations/<Document>.relations.json`: named parts in one record, such
  as reviewer or auditor, with the document's own actions each may take, by workflow state or kind. The app gives them
  with `RecordGrant.as("reviewer")`, moves them with `Baobab.sharing().moveRelation(...)`, ends them with `endRelation`
  and reads them with `myRelations`. Holders open the record, as with a share, and may run those actions on it only;
  a relation never gives write or delete, and the reserved actions are refused when the server starts.
- Calling a document method allows its action from a relation to that record as well as from a role.
- `hasPermission(#id, 'Document', 'action')` now answers for that record: its role, record scopes, shares and relations.
  Before, it asked about the document type only, so a record outside the caller's scopes was allowed.
- `@BaobabCan(document, action, record)` guards a method with the same check, and apps can put it on their own
  annotations.
- Share lookups by recipient use a new index on Record Share (recipient, type, record), and single-record checks find
  the record by its id. On PostgreSQL with 50,000 shares, a check for someone with no part in the record went from about
  5 ms to 0.1 ms, and a list of the records shared with one person from 18 ms to 6.5 ms.
- Desk's Share panel shows a relation as its label, without access or stop controls.
- The Task example shows them and other recent features. A project's **Sponsor** may activate that project. When a
  project becomes active, Task prints its brief, with the letterhead and a QR code, and attaches it. Its assistant reads
  one project's progress with `Baobab.query` in an `async` group, behind `@BaobabCan`. The Project form has a Help tab,
  and the overdue reminders run as a batch.

### Report schedules show who gets them

- A Report Schedule has a **Delivery** tab: the Notification Rules that send it, and its last runs with their result,
  rows, who they ran as and the file. `Baobab.reports().delivery(schedule, runs)` and
  `GET /api/reports/schedules/{schedule}/delivery` give the same, with rules only for readers of Notification Rules and
  a file only for those who may open it.
- **Send to...** adds a Report sent rule for the schedule, to a role or a person.
- **Choose filter values** asks for the report's own filters instead of having them typed as JSON.
- Fixed: `Baobab.get` and the other static reads found only document types with their own Java class. They now read
  every defined type, such as Report Schedule and documents made in Desk.

### Report builder

- Drag fields from the left onto the report's columns, where you want them, and drag a column by its handle to move it.
- A date column can show its year, month or day, so records can be counted by month without a formula.
- Choose which columns a summary is grouped by; until now it was every column without a total.
- A formula column has a **+** that inserts a field or a function where the cursor is.
- A saved report reopens in the builder with its order, totals and date choices as they were saved.
- The builder is now a set of small parts sharing one draft, each under 250 lines, instead of one 726-line file.

### Start-up banner

- The server starts with a Baobab banner showing its version, Spring Boot's and Java's, the port and the docs address.
  `BAOBAB_BANNER_MODE=off` leaves it out.

### Desk opens faster

- Desk's main script is about half its old size: 600 kB (152 kB compressed), down from 1.15 MB (263 kB). The form renderer
  now loads with the first form, not at sign-in, because Desk takes its root setting from the new `vant-flow/config`.
- The size budget now fails the build if the first download grows past 1.1 MB.
- The record screen is split into parts: the Version changes view, the Document Settings panel and the password form
  are their own components. The Activity panel and the report viewer keep their templates in their own files.

### Single sign-on for services and sign-outs

- **Read-only API** (`api.read`) under a Connected App's **May Use** (renamed from May See): its tokens read with the
  person's or service user's permissions, and every request other than GET, HEAD and OPTIONS is refused with 403.
- Access tokens name their audience: the app and `baobab-api` (`baobab.security.sso.api-audience`). Baobab refuses
  tokens made for another audience, and the docs show how other services check Baobab's tokens.
- A Server app with Acts As may have no Return Address: services use it, nobody signs in through it.
- **New secret** keeps the previous secret working for 24 hours (`baobab.security.sso.previous-secret-overlap`), so an
  app's servers can change over. **End all sign-ins** (`Baobab.connectedApps().endSignIns`, `POST
  /api/connected-apps/{name}/sign-ins/end`) signs everyone out of an app and ends its tokens, a page of people at a time.
- **Sign-out Notice Address**: Baobab sends OpenID Connect back-channel logout tokens to a Server app when someone's
  sign-in to it ends (removing the app, a new password, signed out everywhere, deleted, End all sign-ins).
- A replaced signing key stays published at least as long as an access token can live.
- Baobab warns at start when the SSO issuer is not HTTPS outside localhost.
- `@baobab/web`: the browser returns to the page sign-in started from, sign-ins started in two tabs no longer clash, a
  scope without `api` signs in through `/userinfo`, and `logout()` revokes the portal's token.

### Assistant limits that hold

- The assistant's daily and monthly token allowances are kept in one table every server shares. Each model step
  reserves its likely size first and settles what it used after, so requests running at once, or on other servers,
  cannot all spend the same remaining allowance.
- Max tool calls also limits calls the user approves on cards: approving a batch of four with one call left runs one.
- **Stop** in the chat ends an answer; so do closing it or losing the connection. No further model step or tool starts,
  the provider's stream is cancelled, and an answer stops starting steps after 10 minutes.
- A question longer than the history budget is cut with a note, and each step's whole request is kept to about 200,000
  characters by shortening the answer's oldest tool results first.

### Large lists, service tokens and sign-out

- REST lists page with a cursor as well as an offset: a full page has an `X-Next-Cursor` header, sent back as `after=`.
  Page 10,000 costs what page 1 does, and records saved meanwhile neither repeat nor go missing. Desk's lists use it.
  `DocumentService.getPage` does the same in Java. Lists now end their order with the record's id, and empty values of
  the chosen field sort last.
- A form with many files reads their details in one request (`GET /api/core/files/metadata?ids=`, up to 100); a file
  that's gone shows as "File not available" on its own field instead of failing the form.
- Link fields search with only the fields their options show and copy, not whole records.
- A Server app's token is checked against the token Baobab issued: revoking it stops it at once, and one asked for
  without the API can't call it. Audit events name the Connected App a call came through, and a Server app acting as
  itself is recorded as a machine.
- The daily clean-up of finished app sign-ins deletes a thousand at a time; a person's list of apps shows at most 200.
- Signing out, or the session ending, clears the notification bell and the assistant's status as well, and answers
  to requests from before are ignored. In `@baobab/web`, a 401 to an old request no longer signs out a newer login,
  and a login that answers after `clearSession()` doesn't sign back in.
- A late save no longer changes the record now on screen, and the print builder shows the newest preview.
- Leaving a form with unsaved changes asks first, as the builders do; so does closing the tab.
- Portals learn where Desk is from a `baobab-desk-url` meta tag instead of guessing port 4200.

### Fixed: paced channels, schedule rights and failed sends

- With a paced channel set up, the sweep's second page of waiting deliveries failed and was skipped, so retries
  drained at 200 a minute. Every page is read again, and a failed read is logged instead of ignored.
- A paced channel's lane no longer re-reads a delivery it just tried and could not move; that one waits for the next
  sweep instead of the lane reading the database in a loop.
- A large notification that stopped before reaching everyone settles as Partly sent, or Failed when it reached no one,
  instead of Sent.

- A channel with Sends per second no longer stalls other notifications when its backlog is larger than its queue. The
  sweep leaves paced channels out; each channel's lane reads only as many waiting deliveries as it has room for, and
  reads again when it empties. Before, 3,000 waiting webhooks at one a second held up a 2,000-person inbox notice for
  minutes and sent the database about 260,000 statements in 30 seconds.
- Lanes and send rates are kept per workspace, so two workspaces with a channel of the same name never share one.
- A report schedule that runs as the workspace checks the Run as workspace right again at every run. Someone who lost
  the right, or was disabled, no longer keeps receiving every record. The activity record of a run says `run_scope`.
- A REST or Java send is one transaction: if any part fails, nothing is kept Queued.
- Reading a large audience's people is retried like its pages; when it still fails, the notification settles instead
  of staying Queued. Batches gain `whenFailed(method)`, called once when a batch gives up.
- The staging table and the delivery and inbox indexes are made when the server starts, not by the first request.
  An inbox gets one item per notification and person, even after a crash.
- A failure reason stored on a notification is a short message; SQL and database errors go to the server log.
- Mistyped named users are counted in `named_not_users`. Deleting a notification removes its staged people.
- The notification sweep runs every minute (`baobab.notifications.sweep-interval-ms`, was 15 seconds); a queue or lane
  that empties still reads its next deliveries at once.

### Fixed: large notifications

- A large notification sent by a person (REST or Desk) is filled in with only what that person may see of the record,
  as a small one is. Before, values a field policy hides could reach a role of more than 100 people.
- A page of a large audience is written in one transaction and skips people already written, so a stop or a retry
  never sends someone the same notice twice.
- A failed batch page is tried up to five times (1, 2, 4 and 8 seconds apart) before the batch fails, for every
  `Baobab.batches()` run. `BatchPage.attempt()` and `lastAttempt()` tell the handler which try it is. A notification
  whose audience still fails settles on what was written and records how many people it did not reach.
- Notification Delivery has indexes on notification + status and notification + recipient, and PostgreSQL has an index
  holding only waiting deliveries for the sweeper. A notification's status is counted only once nothing waits.
- The sweeper runs every 15 seconds (it ran every 60, against its documented 15), reads waiting deliveries a page after
  the last, and runs again as soon as the workers' queue empties, so a backlog clears at the workers' speed.
- A channel with Sends per second sends from its own lane on each server and no longer holds the shared workers.
- Named people of a large notification are kept in the database rather than in the job, and are sent to the database
  as one array, so any number can be named by an app's resolver. Named people who are not enabled workspace users are
  counted on the notification (`named_not_users`).
- Hooks waiting when the server stops become background jobs in their own workspace; before, none did.
- A batch source's empty page that still has a next key no longer ends the batch.
- A report schedule's claim and its run's job are written in one transaction.
- A notification whose deliveries were all skipped settles Suppressed, as a small one does.

### Files from code

- `Baobab.files().store(name, path or stream, Options.in("folder").attachTo(type, name))` stores a file app code makes in the same store, with the same File record and checks as an upload: private by default, a public file needs File's publish right, attaching needs the right to change the record. A folder needs no setting up. Report exports keep their own `exports` folder.

### Java engineering fixes

- `Baobab.service(...)` and lookups by name return the transactional service Spring injects, not the bare object: a save that a hook refuses after writing now leaves no row on every Java path. Lookups by name are one map read, and two document classes with the same name are logged.
- A record's cached copy carries its version, so a commit or read that finishes late no longer replaces a newer copy, and a deleted or renamed record is not brought back by a late write.
- A hook that waits as a background job when the server is full keeps the event: the record as saved and its previous version (up to 48 KiB together), so `hasChanged` and old values mean what they did. `context.metadata().get("replayed")` says `event` or `current`.
- Closing an async group waits up to five seconds for the forks it stopped to end, and logs any that ignore interruption, instead of returning while they still run.
- The Java bot SDK's 60-second limit covers the whole answer, body included: a manager that stalls mid-answer is given up on with `TRANSPORT_TIMEOUT`, effect unknown.
- Tree paths and SQL report setup no longer start a spare async engine of their own when Spring provides one.
- The Task example's project activation is one transaction on every path, so a refused activation keeps no first task. CI now runs the Task app's own tests.

### Report schedules can run as the workspace

- A schedule's new **Runs as** choice: **The person who saves it** (the default, as before) or **The workspace**, which reads every record of the workspace. Saving a schedule that runs as the workspace needs the new **Run as workspace** right on Report Schedule, on every save. The person field is now labelled **Saved by**.
- `BaobabSecurityService.callAsWorkspace(tenant, work)` runs trusted app work as the workspace, next to `callAsUser`.

### Help tabs on core forms

- Core forms with a help section (Client Script, Email Layout, Notification Channel, Notification Rule, Notification Template, Print Layout, Report, Report Schedule, Role Permission, Web Page, Workflow, Workflow Delegation) now show it as a **Help** tab next to the form instead of below it.
- A form's Help tab is always its last, however the form was written, and custom fields another app adds go into the last tab before Help, not under the help text.
- A tabbed form's tab bar no longer lets the form show through above it when it is stuck at the top while scrolling.
- Long field descriptions moved into the Help tab, under **Fields**. The values an event or trigger fills in (`{{ data.* }}`) are listed at the top of the Help tab on Notification Templates and Rules, not under a field.

### Changed

- A Notification Template refuses a placeholder that could only be empty, such as `{{ name }}`, and names the form that
  works (`{{ doc.name }}`). Under **Send for**, the template shows the `{{ data.* }}` values the event fills in; a rule
  shows under **Subject** what its trigger fills in.
- Report schedules are listed on the Build home.

- **`Baobab.batches()`**: work over every matching record, or over a source of your own, a page at a time inside one resumable background job. Pages follow the record id, so none is missed or read twice while records change; the job saves its place and counts after each page and carries on after a restart; the last page is marked. Pages are read as the person who started it (their record limits and hidden fields apply) unless `.asSystem()`. `.select(fields)` reads narrow rows. `BaobabPages.each` / `all` read every record in pages in code. A build check fails on a new list read that stops at a fixed number.
- **Size never fails a read.** Page sizes and query limits past the largest are read as the largest instead of refused, and 0 means the default. One setting, `baobab.pages.size` (200), sets the page size of the framework's own reads. The query builder has cursor pages, `pageAfter(after, size)` (`rows`, `more`, `next`), and `each(size, rows -> ...)`. CSV and Excel exports hold every row (the 1,000,000-row refusal is gone; Excel goes on to a new sheet at its 1,048,575-row limit, `baobab.reports.excel-sheet-rows`). Due report schedules are read in pages until none are left. `./mvnw test -pl baobab-server -Ptight` runs the server tests with every page, queue and worker limit at 1 or 2. **Breaking:** `BaobabDB.getList(Class, Map, Fetch...)` is removed too; `NotificationOutcome` gains `total` and `waiting`; `baobab.notifications.max-recipients` and `audience-page-size` are gone.
- Notifications to many people: up to 100 (`baobab.notifications.inline-recipients`) are written with the sending change; a larger audience is written by a batch, a page at a time, with mutes read per page, and the notification's status settles from every delivery, counted in the database, once the last page is written. There is **no cap on the audience** (it was 500, and a larger role made the whole notice fail): workspace users from roles and names are read as one database condition, so a person named and in a role gets one delivery, and memory holds one page. One request names at most 1,000 recipients; a role reaches any number. `sendNow()` on a large audience returns Queued with `total()` and `waiting()` instead of refusing. Notification Channels have **Sends per second**, for a provider's rate limit. The sweeper reads 200 at a time and keeps handing deliveries over while the workers have room. A report schedule shares its file with a rule's roles by one role share each.
- Framework reads that took only the first N records now read every page: role permissions (sign-in and workflow setup), date-based Notification Rules, rules per workspace, delivery statuses, due scheduled jobs, mark all read, draft attachments, notification preferences, published workflows, active workflow delegations (the 500 cap is gone), older workflow versions, a role's permission rules when checking for duplicates, the assistant's token totals and the roles that may write code. **Breaking:** `BaobabDB.getList(Class, filters, Fetch...)`, which quietly returned at most 1,000 records, is removed; give a limit, or use `BaobabPages`. `getList(Class, Map, ...)` refuses more than 1,000 matches instead of cutting them.
- Reports: **schedules**. A Report Schedule exports a report every day, weekday, week, month or on a cron expression, as Excel, CSV or PDF, and sends it through Notification Rules: a rule on Report Schedule with the new **Report sent** trigger decides recipients, channels and wording as for any notice, and everyone it reaches gets a Read share of the file. With no rule, the person it runs as is told. It runs as the person who last saved it, who must be able to run and export the report; filters left out take their default at each run, and "Only when it has rows" sends nothing for an empty report. Last result, rows, next run and the job show on the schedule; Run now in Desk, `Baobab.reports().runSchedule(name)` and `POST /api/reports/schedules/{name}/run`. Press Schedule on an open report to start one with its filters. The report builder adds **Formula** columns and picks a Link condition's record by searching instead of typing its id.
- SQL report setup on PostgreSQL: a pass stops after three tables whose locks are held (as during a backup) and leaves the rest for later, each held table is left for 30 s from when it was found held, a save never runs a pass itself, and a table lock is waited for at most half a second, so readers queue behind setup for no longer than that. A refused report says "still being set up" only when a table it reads is waiting. Background work counts its time limit from when it starts, so a hook that queued behind others is not stopped before it runs.
- `Baobab.async()` under load: work past a name's limit waits in memory with each workspace in its own queue, taking turns, so one busy workspace no longer holds up the others. A name is full when its oldest task has waited `baobab.async.queue-wait-seconds` (30) or the server holds `baobab.async.background-limit` (now 5,000) tasks. Then an async hook becomes a background job and runs later as the person who saved (a delete hook runs on the saving thread), `job(bean, method, args)` does the same, and `whenFull(REFUSE | RUN_HERE | WAIT)` chooses for `background` and `afterCommit`. The `hooks` limit is now half the main database pool (7 by default), so a burst of hooks can't take every connection. The server log says once a minute per name how many were moved, refused or run on the caller's thread.
- SQL report setup on PostgreSQL has two connections of its own, so many report saves at once no longer hold up each other or every other request; a save waits at most two seconds for setup already running. A table whose lock a reader holds is left for 30 seconds, then a minute. A report login's database connection limit covers all servers (`baobab.reports.sql.login-connection-limit`, default 10), and idle connections of other workspaces close when a server reaches its cap. Sorting a summary by a linked column keeps to ids for people who can't read the linked type. On managed databases the warning names every form of `pg_logical_emit_message` still open, and the docs give the statement for each PostgreSQL version.
- `Baobab.async()` runs work that waits on virtual threads as the person who started it, with a time limit: `group()` for several calls at once (the first failure or the limit stops the rest), `each` for many items a few at a time, `call` with a fallback, and `background` / `afterCommit` without waiting, whose failures go to the Exception Log. Names can be capped per server (`baobab.async.limits`), and background work is refused past `baobab.async.background-limit` (`BaobabAsyncException`, `BB-53` too long, `BB-54` busy). Async hooks, SQL report setup and tree path filling now run through it. A full server now skips an async hook and logs it, instead of running it on the saving request's thread; `baobab.async.core-pool-size`, `max-pool-size` and `queue-capacity` are gone.
- SQL reports on PostgreSQL set themselves up in the background, only on tables that need it, skipping tables another server is busy with and trying again after 30 seconds; a password that stops working is set again; logins have a connection limit and the least recently used pool is closed when the server's cap is reached; columns counting tokens are readable; on a superuser login `pg_logical_emit_message` is taken from everyone, otherwise the server logs the statement to run. Summaries sorted by a Link column follow the records' titles. Database sessions are named `baobab` and `baobab-report`, slow report pages are logged, and `baobab.datasource.statement-timeout` (`BAOBAB_DB_STATEMENT_TIMEOUT`, off by default) can limit the server's own statements. The reports page says how backup and BI logins read past row security, and how SQL reports show a linked record's name.
- Report builder: Desk builds a Query report by choosing the document, columns (with a linked record's fields), totals, order, fixed conditions and filters people fill in, beside a live preview; it writes the same Report record. `GET /api/reports/fields/{type}` lists the fields a person may report on. The report screen is laid out like a Desk list, with filter chips, icon buttons and the same table and pager.
- Summary reports group by a linked record and show its title (two projects with the same name stay apart); the builder's preview reads the draft exactly as the saved report will (`POST /api/reports/preview`).
- SQL reports on PostgreSQL: one shared row policy per table instead of one per workspace, set up on its own connection with a two-second lock wait and row security before any grant; secret columns are no longer granted; login names are hashes and passwords come from the site key, sent as SCRAM verifiers; all SQL report connections on a server are capped (`baobab.reports.sql.max-connections`); a workspace's first SQL report now saves. Tables may be written with or without quotes, and Link filters are cast to ids. A PostgreSQL test covers them (`BAOBAB_POSTGRES_TESTS=1`).
- `/api/query` shares the reports' limit on concurrent heavy reads; every report page read is recorded, not only the first; date functions on non-date values and Query reports without columns are refused when saved.
- People who may run but not change reports see only the reports they may run. Notification Rule subjects and messages refuse unknown placeholders. A User saved over REST with a `password` is refused with the endpoint that sets it; Yes/No fields accept 1 and 0 on PostgreSQL.
- Reports: SQL reports on PostgreSQL run as a read-only login per workspace that the database keeps to that workspace's rows, with typed filter values; the database checks Query and SQL reports when saved; the first page counts and totals, later pages only say whether more follow; headings use field labels and Link columns show titles; a filter sent empty clears its default; exports need the new Export right, run on a reports queue, fail instead of stopping at 1,000,000 rows, and are deleted after 30 days; Excel and PDF add the total line, PDF the filters used and stops reading at 5,000 rows; report pages are limited per server and person and recorded as `report.viewed`; `GET /api/reports/{name}` for the report screen.
- Desk reports: Link filters search and keep the record picked, Check filters are Any/Yes/No, changed filters show "Run again", exports use the filters of the rows shown and link to their job; the notification tray downloads file links; the print preview lists records by title.
- Printing: a design placeholder that names no field is refused when the layout is saved.
- **List exports on the server:** Desk's list export now writes CSV, Excel or PDF in a background job and sends the file in a notification, so the 1,000-row limit is gone (every row). The file keeps the list's filters, search, order and columns, holds only what the person may read, and shows linked records by their title. REST `POST /api/reports/list/{type}/export`. Apps ship reports as `baobab/reports/*.report.json`; the Task app ships three. The Report form has a Help section with examples.
- **Reports:** a Report record saves a question about your data, from a query (as the viewer may see it), read-only SQL (behind the new Write and Run SQL reports rights) or an app's `BaobabReportSource` bean. Desk shows it page by page with its filters and a totals line; CSV, Excel and PDF exports run as background jobs and send a Report ready notification with the private file, and each export is recorded in the activity stream. Java `Baobab.reports()`, REST `/api/reports`.
- **Queries:** `Baobab.query("Invoice")` reads one document type as the person asking may see it, as one SQL statement on PostgreSQL and H2: columns, fields of linked records up to 3 Links deep (`customer.region`), formulas (`total - discount`, `if(status = "Paid", total, 0)`, `month(posting_date)`), filters, groups, `count`/`sum`/`avg`/`min`/`max`, sorting and pages of up to 1,000. `total()`, `totals()` over every matching record, `stream()` for exports, `sql()` to read the statement and `spec()` to save it. Permissions, record limits, shares and hidden fields apply; a linked record the person can't read reads as empty. REST: `POST /api/query/{type}`. `BaobabDB.readOnlyQuery` streams a planned statement's rows.
- **Printouts printed as the workspace:** a Notification Rule's new **Printed as** choice, or `printoutAsWorkspace()` on the notification builder, sends one complete PDF of the record to every recipient, outside addresses included, for invoices and statements sent by rules or the system. The PDF is made once per notification. Choosing it on a rule needs Notification Rule's new Send full printouts right (`send_full_printouts`), which System Manager has; REST can never ask for it. Link fields' empty text now reads "Choose a Print Layout" instead of "Reference PrintLayout".
- **Printing fixes:** "From the form" in the Print dialog now prints the form even when the document has a default layout (`layout=form` in REST, `BaobabPrinting.FORM` in Java). Code and Text Editor fields have their values in `doc.<field>`. A design can pick any of a table's first 24 columns, not only the 12 the form prints. Rates, prices, percentages and per-unit columns are no longer totalled automatically. Barcode images accept single quotes, a printout draws up to 500 codes, and a line says how many more were not drawn. An email sent without its PDF says so, and its delivery notes why. The builder's show-when settings for barcodes appear again, and the User form's Directory link section shows when a user has one. The builder explains when a layout prints from its HTML template. `Baobab.print().preview(type, name, draft)` prints an unsaved layout from Java. A Notification Rule's Printout layout is a Link limited to the rule's document. The docs list date, number and text formatting for templates.
- **QR codes and barcodes:** QR, Data Matrix, PDF417, Code 128, Code 39, EAN-13, EAN-8, UPC-A and ITF. Any layout, letterhead or design prints one with `<img data-barcode="qr" data-value="...">` or the new QR code or barcode block, in the preview, HTML and PDF. `Baobab.qr(text)` and `Baobab.barcode(format, text)` make one as PNG, SVG or a data address, and `GET /api/barcode` draws one for portals and scripts.
- **Linked records:** `Baobab.linked("Task", task, "project.client")` and
  `GET /api/document/{type}/{name}/linked?paths=...` read fields of the records a record links to, by Fill From's dotted
  paths (up to 3 Links, 50 paths), with the caller's permissions, scopes, shares and field policies; secrets and tables
  are refused, and records load batched per type. Print layouts use them as `${linked.customer.tin}` and designs as
  `{{ customer.tin }}`; only the paths a layout names are read.
- **Receipts:** Print Layout papers *Receipt 80mm* and *Receipt 58mm* print one narrow column without page numbers,
  and the PDF is one page exactly as long as the receipt. `BaobabPdfOptions.withRoll(widthMm)` does the same for an
  app's own PDFs.
- Floats with decimal places set print all of them (4.80, not 4.8). A template error names the value it could not
  find. The printing docs' table example now uses `tables.<field>.rows`.
- Fixed: Print Layout previews, on the form and in the builder, ignored the layout's chosen letterhead.
- Fixed: Desk marked a form unsaved after switching tabs, because tick boxes were compared as true/false against 1/0.
- Forms' tabs share the step API: `frm.go_to_step`, `frm.set_step_hidden` and the step events work for tabs, as the
  scripts docs, forms skill and assistant now say.
- **Letterheads:** a new Letterhead document holds the header and footer HTML printed on every page, with
  `{{ branding.logo }}`, `{{ branding.name }}` and `{{ branding.color }}`. One is the default; a Print Layout's
  *Letterhead* field picks another. Baobab ships two, *Baobab (simple)* as the default and *Baobab (company)*, kept up
  to date like shipped print layouts. With no Branding logo, a workspace still named Baobab prints Baobab's logo.
  Links, scripts and outside files are removed when printing. `Baobab.print().previewLetterhead` and
  `POST /api/print/letterhead-preview` show one on a sample page. Branding no longer has printout header and footer
  fields.
- Print design text and headings use double braces, as Baobab's other templates do: `{{ customer }}`,
  `{{ document.title }}`.
- The print builder edits the printout's body, with the document's fields and the blocks in a pane on the left to drag
  onto the page or press. The preview is hidden until the panel button shows it. Top and bottom come from the
  letterhead.
- A form's tables print across the full width, below their section's other fields.
- Forms can show their sections in **tabs** (vant-flow's new *Tabs* flow); Branding uses tabs for Branding and Sign-in
  page.
- Fixed: shipped print layouts could not be added, because Print Layout's form lacked their hidden key and fingerprint
  fields; they are now indexed columns.
- Fixed: Print Layout and Letterhead previews were blank.
- Fixed: the browser's Back on a list went to its first page instead of the page before.
- A table with more than 1,000 rows prints with a "Too many records" warning in the Print dialog; past 10,000 rows the
  rest are left out with a "… more rows not printed" line, and totals still cover every row. Printing no longer
  refuses long tables.
- Going back from a record to its list returns to the page, search and sort you left, not page 1.
- The workflow builder puts a corrections step left of and below the step that returns work, so the return and the
  way back no longer cross. *As JSON* on the Workflow form shows the definition indented.
- Fixed: opening a published Workflow could show "Cannot read properties of undefined (reading 'approvers')".

- A superior's **Reassign** lists their team in its people picker, from a new narrow read
  (`GET /api/workflow/{type}/{name}/reassign-to`, `BaobabWorkflows.reassignChoices`), instead of failing for lack of
  User access. `WorkflowTeams.members(superior, limit)` lets an app list a team; the Organization app does.
- Fixed: in the form builder, picking a Link field's target (or adding a Link field) as the last change before Save was
  lost, because Desk put back the saved design when it loaded the new target's fields.
- Link fields show a record by its naming field (a text field labelled Name, Title and the like), as the server does,
  instead of its code. Workflow banners, route text and the guided editor name approver rules by their labels, fields
  by their labels, and reassigned people by name. Empty dates show blank instead of "Unknown date". A copied
  workflow's approver whose field was removed shows as "Missing … (choose again)".
- Printouts can be emailed: **Send** in the Print dialog, `Baobab.print().send` and `POST /api/print/{type}/{name}/send`
  email the PDF to up to 20 people, roles or outside addresses. Each person's PDF is made at send time as they may
  read the record; outside addresses need permission to share it.
- Notifications can attach the record's printout: `attachPrintout([layout])` on the builder, or **Attach the
  printout** on a Notification Rule. Channels opt in through `BaobabNotificationChannel.attachments()`; the SMTP
  email channel does. New system event `baobab.printout`.
- Desk: the Print Layout form has **Open builder**, a visual print builder for the layout's header, body and footer
  (vant-flow's page builder with print blocks), with the server's printout of a chosen record beside it, and **Start
  from the form**. Print blocks include **Approvals** (who decided what, and when, from the workflow) and **Sign-off
  lines**; any block can be boxed, and blocks can take two thirds or three quarters of the width.
- Print Layouts can be built from blocks: a `design` with header, body and footer zones of fields, field groups,
  tables, text and headings with field placeholders, images, dividers, spacers and page breaks, placed side by side by
  width, each with an optional server-checked *Print only if*. Passwords and unknown fields are refused on save.
  `Baobab.print().designFromForm(type)` and `GET /api/print/{type}/design-from-form` give a starter design from the
  form.
- Printing: forms in steps print every step under its title; hidden and *Hide when printing* sections are left out;
  tables print their own columns (only list-view ones past 12) with a total row for amounts; Branding has *Printout
  header lines* and a *Printout footer line* that every printout uses unless its layout sets its own.
- Workflows: approvers, reassigned people and escalations outside a person's units can open the request (shares Baobab
  makes cross unit limits). Waiting and journey text names people and rules instead of codes, and My approvals shows
  link titles. Three optional settings: `on_overdue.notify_superiors` tells each late approver's superior and records
  who was late; `reassign_by: "superiors"` lets a waiting approver's superior give it to someone in their team
  (`WorkflowTeams`, direct reports by default); `notify.on_finish` (default everyone) tells everyone who decided when a
  request is approved or rejected. The people who were waiting hear about a Reassign, and the extra "shared with you"
  notice on each step is gone. Workflow Step lists show Due, Late Since and Closed.
- Workflow builder: Tidy up routes lines that would pass behind a card round the side, each in its own lane, so cards
  never hide a line. Published, disabled and shipped workflows have **Edit a copy** on the form and in the builder,
  which opens a draft of the next version with the same name, steps and layout. **Try it** is now **Test route**. A
  workflow whose document type is gone says so instead of drawing nothing.
- Everyone may comment on records they can open, and keep their own approval delegations, without a role saying so.
  Role permissions offer **share** beside a document's own actions.
- Imports find linked records by title as well as id or name, and a row may link to a record an earlier row of the
  same file creates, so trees import parents first.
- A new numbered series starts with the document's own initials (Leave Request → `LR-…`), not a shared `DOC-`.
- The form builder keeps a Link field's target and the selected field when Desk echoes an older form back. The print
  preview shows the layout's styles.
- Organization: a Responsibility can **Lead the unit**, so Branch Manager, Area Manager or Section Head count as the
  unit's manager for superiors and approvals. New approver rule **Manager of the unit in a field** for requests between
  units; **A responsibility in a chosen unit** covers every responsibility, giving all holders of a committee.

- Printing: every saved record prints from its form with no setup. Desk's **Print** button shows the page, a layout
  picker, Print and Download PDF; hidden and password fields are left out and the saved record prints, as the person
  may read it. **Print Layouts** (Build › Print layouts) change a document type's paper, header, body, footer and
  styles with sandboxed templates, with a preview and one default per type; apps ship them as
  `baobab/print-layouts/*.printlayout.json`. Apps print with `Baobab.print()` or `/api/print`, and make PDFs of any
  HTML with `Baobab.pdf()`, from the new optional `baobab-pdf` module (OpenHTMLtoPDF 1.5.5), whose builder they can
  use for more. Pages load nothing from outside; tables, pages, images and parallel PDFs are capped. The Task app
  ships a Timesheet slip. `frm.print()` opens the Print dialog in Desk.
- A document type can declare indexes over several fields (`"indexes": [{"fields": [...]}]`, 2–4 fields, up to 5 per type), so lists that filter on one field and narrow by others read only the matching rows. The Organization app's Assignment indexes unit, To and From together: listing a unit's current people no longer reads every past assignment. Under a tree record, a list with few matching rows now sorts just those rows, with a chosen sort too, instead of walking the sort field's index through the table; subtrees of up to 20,000 records are sent to the database as one list of ids. Copying a definition with tracking switched on (as workflows do) no longer drops its tree settings.
- Organization app: "who may approve this amount" and committees search one unit at a time, nearest first, so older
  holders higher up no longer hide a nearer one; amounts are bounded (18 whole digits, 6 decimals, not negative); an Own
  Approval Limit needs permission to change Responsibilities, and nobody changes the responsibility or limit on their
  own assignment; answers for people who see only some units say so.
- Migrations wait for each other by asking every second instead of blocking, so one server's lock can't deadlock
  another's concurrent index build. Lists under a tree record check "few rows" with every condition of the list,
  including dates and the person's own limits.
- Lists: `empty or >` and `empty or >=` filters keep open-ended records, such as `["to_date", "empty or >", "@today"]`.
  On PostgreSQL, "descendant of" on a Link sends a subtree of up to 2,000 records as ids and sorts small results instead
  of reading the whole table in date order. Tree columns can add list filters (`listFilters()`), so the People number
  and the list it opens agree; the People count leaves out units the person can't see.
- Migrations on PostgreSQL hold a session lock, so a start can clear a migration lock left by a killed start at once
  instead of waiting 30 minutes. A rule's own 409 message is kept; deadlock causes stay in the log.
- Workflows: an approver rule can offer choices (`variants(documentType)` and `approvers(record, variant)` on
  `WorkflowApprovers`), named in a workflow as `rule:value` and listed in the guided editor one by one.
- Organization app: committees (everyone holding a responsibility in a unit, or the nearest unit above), the holder of a
  responsibility in a chosen unit, approval limits on responsibilities and assignments with "who may approve this
  amount" walking up the units, and superiors several levels up. Each is a Java and REST answer any app can use, and an
  approver workflows can pick.
- Assistant: `browse_tree` shows where a record sits in any tree and what is directly under it; search filters mention
  `descendant of`. The Organization app adds `ask_organization` for questions about units, people, holders, superiors
  and approval authority.
- Trees: a column an app adds to a tree view can open a list filtered to the row (`listDocumentType()` and `listField()`
  on `BaobabTreeColumn`); the Organization app's People numbers open that unit's assignments, and the unit's **People**
  button opens the assignments of the unit and every unit below it as an ordinary list instead of a popup. List filter
  chips show a linked record's title, not its id, and `descendant of` filters read "Unit is Head Office or below".
- Apps: an optional **Organization** app (`baobab-apps/baobab-organization`): unit types, responsibilities, units in a tree and assignments of people to units, with acting holders and dated history. Workflows use it for superiors (Reports To on the assignment, then the unit's manager, then the nearest unit above) and gain approvers "Manager/Head of the request's unit" and limits "People in the request's unit (or a unit above)". Document types can be limited to people's own units, with roles that see every unit. `OrganizationDirectory` and `/api/organization` give units, people, holders, superiors and transfers; sample data loads Example Bank.
- Database: an indexed Link field's index also holds the list order, so lists of records linked to a few values read only their page. Existing indexes are rebuilt once. On PostgreSQL, field indexes are now built and dropped concurrently (new one first, then the old one), so reads and writes continue while a large table is indexed.
- API: two saves that wait for each other (a deadlock) return 409 "Try again" instead of a server error, also when it happens inside an app's rule; nothing is saved.
- Database: `Baobab.db().lockUntilCommit(key)` makes saves with the same key take turns until commit, for rules that read before they write.
- Trees: apps can add computed columns to a tree view with a `BaobabTreeColumn` bean, asked once per page of rows on screen (for example People per unit). `Baobab.db().countBy` counts records per value of a field in one query.
- Forms: Link pickers offer **Create a new …** to people allowed to create that type. It opens in a new tab, so the form being filled is kept.
- App data: sample records can refer to the app's seed records with `$ref`, also when the seed records loaded at an earlier start.
- CLI: the test a new app is created with reads a document instead of `/api/auth/me`, which needs a signed-in session, so it passes.
- Documents: **trees**. Any document type can be marked as a tree in the form builder (**Show as a tree**) or with a `tree` block in its definition: records sit under records of the same type through a Link field, with an optional group field, sibling order, code, tag and up to 3 values shown on the right. Baobab keeps each record's path and level, refuses loops, non-group parents, too many levels and deleting a record that has records under it, and moves a whole branch when the parent is changed. The `descendant of` filter finds everything under a record, in lists, REST, Java and record scopes. Editing a record without changing its parent or group tick costs nothing extra; moves (up to 10,000 records) and unticking a group take turns per type and workspace on PostgreSQL. Records without a place are placed in the background, and `tree/rebuild` places every record again after parents were changed outside Baobab. Child counts stop at 101 (Desk shows "100+"). `descendant of` also works on a Link to a tree type, such as a Loan's branch: records linked to anything under a record, in one subquery. Link pickers to a tree type show where each record sits. A Link can be limited to some records with `link_filters` (`link_config.filters` in forms), offered in the form builder as **Groups only** or **Only records that are not groups** for tree types, and checked on every save. Sample records with new keys in a later app version now load, as seeds do; the Task app's sample records grew to a 16-record category tree, 6 projects and 25 tasks, with Project gaining a Category limited to records that are not groups. New reads: `/api/core/document/<Type>/tree/ancestors`, `paths`, `child-counts` and `under-hidden`, and `Baobab.tree(type)` in Java, all limited to what the caller may read. Desk lists of tree types have a **List | Tree** switch with branches that load as they open, Add under and Delete on each row, and keyboard use. The Task app ships **Project Category** as an example.
- Security: **site key rotation**. A System Manager rotates the key that encrypts Secret values from **Users → Site key** in Desk, after entering their password, or with `POST /api/system/secret-keys/rotate` and `Baobab.service(BaobabKeyRotation.class)`. New values use the new key at once; a background job encrypts every stored secret again, in all workspaces, including table rows and the sign-in signing keys, and **Retire unused keys** then moves old key files out of the key folder. Each step is recorded under Activity and sent to System Managers as a notification. With `BAOBAB_SECRET_KEY` the deployment supplies the new key and Baobab re-encrypts with it.
- Backups: **encrypted backups**. `baobab backup --encrypt` asks for a passphrase, and when `BAOBAB_BACKUP_PASSPHRASE` is set every backup is encrypted, including the automatic ones before upgrades and uninstalls. They end in `.zip.enc`; `baobab restore` asks for the passphrase and refuses a wrong one, or a changed or cut-off file, before changing anything.
- Docs: what to do when the site key is lost or may have been stolen.
- Notifications: the password reset email is registered as a notification event, so its template can be edited like the others.
- Database: databases already on an earlier build of this release now get the new search and dropdown indexes, and the drops: the index rules are part of what decides whether a table needs checking. Search indexes are dropped only by a real schema sync, never by the read-only schema check (`baobab doctor`, `GET /api/system/schema`, Desk's schema notice), and are kept when `pg_trgm` cannot be used at a start. A dropdown field that is already indexed gets no second index. On PostgreSQL migrations stamp their lock in UTC and a stale lock is judged on the database's clock, so it is released after 30 minutes whatever each server's time zone.
- Search: a name kept in extra data (a Data field labelled Display Name, Full Name, Name or Title, such as a user's display name) is searched, with an index on PostgreSQL. The field a type is named after is always among the searched fields, next to the record name, so a record is found by its new value after that field is edited (a renamed project, say); only a user's email, which is their name, is searched once. A name field moved from extra data to its own column gets a new search index instead of keeping the one on the old place.
- Database: the idle check for waiting background jobs uses a small index of waiting and running jobs on PostgreSQL, so it stays quick however many finished jobs are kept. The index is built at start by one server at a time, and built again if a build was stopped part way. Servers sharing a database check for permission changes before using a cached permission, at most every `baobab.security.permission-sync-seconds`, instead of on a timer, so an idle server sends no queries for it. When another server disabled a user or changed their roles, this server also drops its cached users, roles and role permissions (other records stay cached), so the change applies within those seconds instead of up to five minutes, also with the permission cache turned off. System metrics that have not changed are skipped without reading the database. Three indexes made twice are dropped once (users' email and client id, workflow step pools).
- Docs: with several servers on one database, stop them all before an upgrade; how to release a migration lock left by a stopped start.
- Database: an idle server asks once whether any background job waits before checking each queue, and checks less often while none does (up to every minute, `baobab.jobs.idle-poll-max`); a job added on the server still starts at once. The notification retry sweep runs every minute instead of every 15 seconds.

- Apps: **test kit**. `baobab-test` starts a real Baobab server in an app's tests, with the app's documents and beans on an in-memory database: annotate a class with `@BaobabAppTest` and call the API as any user with `BaobabTestClient`. New apps get it and a first test; the Task app has `TaskApiTest`. It is published on JitPack with each release, together with `baobab-ai` and `baobab-server`'s plain classes (`lib` jar), which it needs.
- Apps: two apps can no longer define a document type with the same name. The server refuses to start and names both apps, instead of the second silently replacing the first, and Desk refuses to save a type under a name another app owns.
- CLI: changing an app now also rebuilds the apps that depend on it, after it, so none keeps code compiled against its old API.
- Documents: number fields (Float, Currency) take **Decimals** (`precision`, 0 to 9, default 2), for exchange rates, measurements and quantities. Columns are `decimal(16+p, p)`; changing it converts the column and keeps its values, rounded when places are removed.
- Documents: saving a document type in Desk that fails before its table changes puts the previous definition back; a failure after that says the table was updated and saving again finishes it.
- Sign-in: **Forgot password?** on the sign-in page emails a link (30 minutes) to choose a new password, for accounts with a Baobab password. `POST /api/auth/password/forgot` always answers 202; `POST /api/auth/password/reset` sets the password, ends every session of that account and tells its owner. Links use `BAOBAB_PUBLIC_URL`. `@baobab/web` adds `forgotPassword`, `resetPassword`, `login(user, password, factors)` and `error.nextStep` for a second sign-in step.
- Security: any request without credentials (an app's guest form, for example) accepts at most 64 KB, like sign-in.
- Docs: **Test your app**, a fuller guest form recipe with a checklist, and the known-limits page brought up to date (single sign-on, password screens and forgotten passwords ship).

- Sign in with Baobab: a Server Connected App can act as a chosen user (**Acts As**) and get tokens for its own calls with the standard client credentials grant, for service-to-service access. Each call runs as that user; switching off the app or the user stops its tokens at once.
- Notifications: SMS and WhatsApp are now one **Phone** channel type; the provider you point it at decides how messages go. Existing `sms` and `whatsapp` channels (exact names only, once per database), templates, preferences and rules move to `phone` on start, and app code naming `sms` or `whatsapp` still works.
- Database and search: list search (`search=`) and link pickers look in the record's name, name fields and title-like or listed Data and Text fields (four in all), and match listed dropdowns by their option wording as an exact match on the values, served by an ordinary index on each. Several words each match on their own, so "Ann Moyo" finds a first and a last name kept in separate fields. Other fields stored as JSON are no longer searched by default; name them in `search_in` to search them. On PostgreSQL each searched column has a trigram index (`pg_trgm`), so a search that matches nothing reads a few index pages; table rows and server-written logs get none, so their writes stay cheap, and search indexes no longer wanted are dropped at the next start. Installing `pg_trgm` later adds the indexes at the next start; if its operator class is not on the search path, Baobab starts without them. An index build that was interrupted is dropped and built again at the next start (even if that start fails, the one after still rebuilds it), but never one another server is still building, and a database migration lock left by a killed start is released after 30 minutes (`baobab.schema.stale-lock-minutes`), before any change set runs. Date fields come back as plain dates (`2026-12-01`), not midnight timestamps shifted by the server's time zone, so a record read and saved back keeps its dates. CSV export says when more than 1,000 records match.
- Database: **changed for integrations**: `X-Total-Count` stops at 1,000. Code that pages `while offset < X-Total-Count` stops at 1,000 records; page until a page comes back short, or check `X-Total-Count-More`.
- Database: dates, numbers and checkboxes sent as text are stored with their own type, so saving and filtering them works on PostgreSQL, which refused them before. Every table gets an index for its newest-first list order, and table rows one for their record, added to existing tables on upgrade (without blocking writes on PostgreSQL).
- Database: list totals stop counting at 1,000; `X-Total-Count` then reads `1000` with `X-Total-Count-More: true`, and Desk shows "1,000+". Desk counts once per filter, not on every page. Home numbers stop at 10,000 ("10,000+") and are kept for a minute per person. `DocumentService.countUpTo` is the Java form; `count` stays exact.
- Database: an idle server does far less: a job added on a server starts as soon as it is committed, so the regular queue check runs every 10 seconds instead of every second; System Metrics are copied every five minutes instead of every minute; servers check for permission changes every 5 seconds instead of 2; the connection pool may close every idle connection (`minimum-idle` now 0). The one-time move of form-builder table rows no longer reads every table on each start.
- Database: My approvals asks for each person's roles and status once per request instead of once per waiting step, and searches before checking approvers. Link pickers search in the database before the page limit, so a match past the first page is found.
- Sign in with Baobab: **Connect** and the docs show a Python (FastAPI with Authlib) example, and the docs explain sessions, refresh, `/userinfo` and signing out.
- Security: masked row values count as unseen, so their rows cannot be removed or replaced by someone who sees them masked; a set Secret does not block removing its row, and `false`, `0` and empty values never do. The assistant checks a table set to `null` like any other. MCP keeps `null` arguments, so clearing a field works there too. Table row types must be named exactly (no padding or other case), and a document type needs an app.
- Security: a table save that would remove or replace a row holding values the saver cannot see (rows sent without ids, rows left out, a cleared table) is refused, through REST, Desk and the assistant; the assistant refuses it before the card. Applying a suggested table in Desk matches rows by id or row name and never removes rows.
- Documents: saving a document type whose module no installed app owns is refused; it used to last only until the next restart. App code saves of a record and its rows run in one transaction and check rows before writing. Customizations recognise every spelling of a table field and need its row type named exactly.
- Documents: a table inside table rows is refused when a document type or a customization is saved, and any save carrying rows inside rows is refused instead of answering success and dropping them; such rows were never stored. Types that already have one log a warning at startup. Assistant cards that run a record's method now pin the record, like update and delete cards.
- Security: an allowed assistant card that clears a field now clears it; it used to report success and change nothing.
- Security: clearing a table (`null` or `[]`) keeps rows the saver could not see; new records cannot set hidden row cells; tables inside rows are merged the same way. Assistant update and delete cards are made only for a record that exists, pin its version, and are refused if it changed before the user allowed them.
- Security: when an assistant reply waits for the user, how its other calls stood is recorded; a call that could not run then is never run when the user answers, whatever they answer. Workflow decisions must name the step that was read and are refused if it moved on, including over MCP.
- Security: saving a table keeps rows a field policy hides, refuses the same row id twice, starts a new row for an id from elsewhere, and does not let hidden cells be set; the assistant cannot set hidden row cells, and applying a suggested table keeps cells a suggested row does not mention.
- Security: record text reaches the model as one JSON string with `<`, `>` and `&` escaped, so it cannot contain a tag. Typed field reads that fail name the field and type, never the value.
- Apps: `BaobabDocument.fieldValue(fieldname, Type.class)` reads a field as a type, from a real column or extra data, converted like request JSON; `HookContext.value` and `oldValue` now convert the same way instead of returning `null` when the stored type differs, and refuse a value that cannot be converted. `BaobabJsonUtils.convert` is available to apps.
- Security: an assistant workflow action is tied to the step the user was shown, so an approval card left open cannot decide a request that was returned, changed and resubmitted. `workflowAct` now takes the step from `workflowRecord`.
- Security: the assistant's workflow reads (My approvals, a record's workflow, open requests) and the Task totals tool ask first and are audited like record reads; their titles and summaries leave out fields hidden from the assistant and follow field policies. Apps mark such tools with `@BaobabAiReadsRecords`.
- Security: turning the assistant off in AI Settings also turns off MCP for that workspace.
- Security: saving a table no longer erases row values the saver could not see. Rows that keep their id get back, from the stored row, what a field policy hid or masked, through REST, Desk, imports and the assistant; the assistant also keeps cells hidden in AI Settings and sees row ids so it changes rows in place.
- Security: record text cannot close the assistant's data block in any spelling: look-alike and invisible characters are folded, escapes decoded, and the block's name broken up.
- Security: an assistant workflow decision's step is pinned by the server when the card is made, and the card shows the step, revision and the record's main values. Reads that can span document types (workflow reads, app tools marked `@BaobabAiReadsRecords`) never name a type, so they ask every time; "Allow ‹type› for this chat" appears only for reads of one named type. My approvals for one type shows only that type's recent decisions.
- Security: `GET /api/ai/status` returns the assistant's provider, model and key source only to people who may configure it, and `can_run_sql` is true only when the SQL tool can actually run for the person.
- Security: tables made in the form builder that name a row type are real tables, so Secret columns in their rows are sealed, hidden columns stay hidden, and rows are reached only through their record. On start, rows still in a parent's JSON move into the row type's table, are sealed, and the table's old values leave Version history.
- Security: the File `publish` right is checked on every save of a File, not only uploads.
- Security: sign-in limits drop the least protective counter when full instead of refusing newcomers; wrong API and connected-app secrets count per address; password changes, verifications and sign-in have separate counters. The connected-app token endpoint now limits wrong secrets.
- Security: `server.forward-headers-strategy=framework` is refused at start (it trusts `X-Forwarded-For` from anyone); use `native` with `server.tomcat.remoteip.internal-proxies`. Development sign-in answers only on `localhost` and `127.0.0.1`. Clients never set `docstatus`, and text with a null character is refused with 400.
- Security: assistant replies make only Desk's own pages clickable.
- Limits: each person may make `baobab.security.heavy-requests-per-minute` (30) assistant, MCP and import requests a minute on each server; 429 with `Retry-After` beyond.
- Configuration: the main settings read short environment variables (`BAOBAB_DB_URL`, `BAOBAB_SERVER_PORT`, `BAOBAB_FILES_PATH` and others) with the local default after the colon, listed in the configuration docs and checked by a test. Spring's own names still work.
- Security: the assistant cannot filter or sort by a hidden field, whether filters arrive as a list or as text, and its approval card and audit summary show the filter that actually runs; fields hidden on a table's row type are removed from the rows it reads. The open record's or form's values are sent as a separate message marked as data, never inside the instructions, and text in them that reads like instructions is recorded as `ai.suspicious`. Audit events of calls about one record point at that record, with the conversation in the details.
- Security: the File list shows a file only to its uploader, to anyone for a public file, and to people who can read the type of record it is attached to. A grant on File alone no longer lists every private file.
- Security: the embedded database, the log folder, backups and restore staging are created readable by the server's account only. The server refuses to start with the development sign-in headers or the H2 console on unless it listens on `127.0.0.1` only. The docs say backups hold the database and the site key together and must be stored like the key.
- Security: the assistant's SQL runs only on a connection the deployment sets (`baobab.ai.sql.url`, `username`, `password`, `workspace`), never the application's own and never on H2, and only in one workspace; without it the assistant cannot run SQL. Changing a notification channel's host, port, URL or security, or the assistant's provider or base URL, needs its stored password or key entered again. SMTP servers follow the same private-address rule as webhooks. Request bodies are capped (64 KB before sign-in, 10 MB after; 413 beyond) and one text value holds at most a million characters. Making a file public needs the new `publish` action on File. A person keeps at most 100 unsaved-form uploads and 10 unstarted imports, and a daily job removes them after a day and a week. Bad file names, folders and stores answer 400 without storage paths.
- Security: uploaded files that a browser could run (HTML, SVG, XML, scripts and any type not known to be safe) are always downloaded, never shown in the page; images, PDFs, plain text, CSV, audio and video still open in the browser. Every file response has `nosniff` and a policy that allows no scripts. Desk's Content Security Policy now loads images only from this server, so images linked from other sites in templates or Html blocks must be uploaded. Html fields, Text Editor content and Html page blocks are cleaned before they show (vant-flow). The assistant's system facts list roles, other than System Manager and Developer, that may write form scripts, web pages or templates.
- Security: creating a record only ever adds one. An `id` or `docstatus` sent with a create is ignored, an existing `name` answers 409, and `DocumentService.insert` refuses an id that is already stored, so a user with Create cannot overwrite records or pull them out of someone else's reach. A new record takes only the draft uploads its own form made, never another record's files. The server sets who wrote a comment, and only the author can change it (author, System Manager or Developer can delete it). Rows of table fields are read and changed only through the record they belong to: `/api/document/<row type>` now answers 403, and `BResourceRegistry.isTableRows` tells apps which types these are.
- Security: write permission on User no longer leads to more rights. Except for System Managers and Developers, people give only roles they hold, and manage (edit, disable, delete, set passwords, issue API credentials) only people whose roles they hold. Deleting a User removes their Baobab password, directory link and sessions, so a new account with the same email does not inherit them. Wrong passwords count per account and address, so guessing from elsewhere cannot lock someone out; wrong API secrets are limited too; the limits apply however the sign-in path is written. Directory linking by email skips the built-in administrator, System Managers and Developers, and removes the linked person's Baobab password. A sync that finds nobody, or under half of those it linked, disables nobody. People the directory has not linked can change their Baobab password while directory sign-in is on. Check connection sends the lookup password only to the directory in use, and trusts an issuer only if it signed the certificate.
- Directory sign-in: **Check connection** on the directory settings connects to an `ldaps://` address, by name or IP, and shows the certificate's name, issuer, fingerprint and expiry before anything is trusted. Confirming with your password trusts the issuer for directory connections only (`.baobab/directory-trust.pem`, never the whole server) and either switches the address to the certificate's name or keeps the IP checked against that name; no certificate commands. New REST: `POST /api/authentication/ad-settings/check` and `/trust`, and `GET /api/users/sync` for the last and next sync, shown with **Sync now** on the settings screen. New setting `certificate-name`. A sign-in that fails on the certificate says so and points to Check connection. While directory sign-in is on, accounts the directory has not linked (administrator, developers, service accounts) keep signing in with their Baobab password; linked people sign in only through the directory.
- Directory users: a lockout after wrong passwords is no longer copied to Baobab as a disabled user; sign-in says why the directory refused a correct password (locked, disabled, password expired, account expired), with the new error code `ACCOUNT_BLOCKED` (403) and `BaobabAuthenticationException.Reason.ACCOUNT_BLOCKED`. The first sign-in always adds the person (the `provision-on-login` setting is removed), or links a user an administrator added with the same email, keeping their roles. Users sync from the directory on the 1st and 15th of each month (scheduled job `identityJobs.synchronizeAll`); people the directory no longer lists are disabled, never deleted, and people the directory disabled come back when it enables them. A sync's result now includes `disabled`. The User form's directory fields show as a read-only **Directory link** only when filled, and a new user's form says when people sign in with their directory account.
- The assistant can read system facts for anyone: sign-in method, directory sync schedule and last result, job and error counts, published workflows and installed apps, without secrets (`read_system_facts`).

- Disabling a published workflow works again for workflows saved by an earlier version of the editor. A record saved while its workflow was off joins it once the workflow is on again, without being saved again. The form says when nobody can get a request through. User pickers leave out disabled people. A reassigned person reads as "(… also counts)". A published workflow's tables are read-only on screen, not only when saving.

- Workflows and people who leave: a disabled person cannot decide by any route; a step whose remaining approvers have all been disabled shows under **Nobody can decide**; Reassign refuses someone who is not an active user with a plain message instead of a server error, and the form names the reassigned person with their group. Someone who decided an earlier step is told so instead of "Waiting for …". A locked field's advice mentions returning the request only when the step can. A read-only table, such as a published workflow's steps, can no longer be typed into.

- Workflow due times show the hour ("due 24 Dec 2026, 14:30"), and once passed the form and Journey say "overdue since …". A refused Publish shows one clear message instead of also a raw HTTP error. Home lists add the last-changed time to rows that would otherwise read the same, such as copies of one workflow. The Workflow name's hint now fits the guided editor.

- Workflows: a button on the maker's own step (draft or corrections) can no longer end a request as approved; publishing refuses it and older published versions refuse the click. Switching a workflow from JSON to the guided editor fills the steps, approvers and buttons at once. The builder names a deputy by their name after reopening. The form's approval line says what it waits for once, and workflow screens write dates one way ("26 Dec 2026"). Branch routing help now says it needs an app that provides such a rule.
- The form builder fills the shortest column first when you click a field with nothing selected, and a new document type no longer saves a placeholder description on its first section.

- An app's home can be one of its web pages instead of blocks: choose it under **Customize › Shows** (design rights only) or ship `"web_page"` in `home.page.json`. Web pages gain **Opens**: their own window or inside Desk at `/desk/page/<route>`. Page scripts show in developer tools as `baobab-pages/<route>.js`, and the `baobab` helper gains `count` and narrow `list` options (`fields`, `where`, `order_by`). Task ships **Task console** to try it. A private page opened while signed out now asks you to sign in and comes back to it, instead of saying you have no access.
- A **Build** home gathers document types, a new document type, apps, workflows, client scripts, web pages and files, with counts and recently changed scripts and pages. The sidebar's Build group is now Build, Documents and Apps, and Desk's first page has a Build shortcut for people who build. A shortcut to an address can name a document so only people who may read it see it.
- Desk's first page no longer lists the apps (they are in the sidebar), so it reads the same whatever is installed: shortcuts to My approvals, Shared with me and the assistant for everyone, and for administrators counts of active users, published workflows, failed jobs and errors, with recent record changes and exceptions.
- A document whose label was left as its code name reads as words everywhere (`LeaveRequest` shows as "Leave Request").
- A home leaves out shortcuts, numbers and lists about documents the person may not read, instead of showing "You do not have access". Lists of record changes name the record that changed, with its document type, who changed it and when, instead of an id.
- The Desk sidebar is shorter: related screens share a home. **Users** holds roles, permissions and connected apps; **Notifications** holds channels, templates, rules, the email layout, notifications sent and deliveries; **Jobs** holds background jobs, scheduled jobs and app events; **Logs** holds exceptions, record versions and metrics, with error counts. The Access group is gone; Users is under Settings.
- Saved directory sign-in settings can be applied without a restart: **Apply now** asks for the administrator's password again, counts wrong tries towards the sign-in limit and is recorded as `security.authentication_settings.apply`. `POST /api/authentication/ad-settings/apply` does the same.
- **Users** in the sidebar opens a Users home, like the Workflows one: shortcuts to users, a new user, roles, permissions and connected apps, user counts by status, recent users and roles, and **Authentication settings** for people allowed to change them. While those settings are turned off on the server, it says how to turn them on.
- **Add user** opens a new user form; it led to the home page before.
- Each row in **Files** has a **Share** button for that one file; for someone who may not share it, the panel says who can instead of showing an error.
- In the workflow builder, hovering a line shows a band along it with small handles where it runs and turns, so it is clear the line can be dragged to bend it.

### Workflow setup reads plainly

- Publishing a workflow when another is published for the same document offers to disable that one and publish
  this, in one step (`POST /api/workflow/editor/{name}/status` with `replace`). Publish, Disable and Enable reload the
  form, so it no longer shows Publish and version 0 after publishing.
- Problems in the guided editor and builder use their own words: steps, buttons, conditions and Approved by.
- **Worth checking** also warns when the document has no title field, or when no role may create its records.
  My approvals shows a document's first short fields when it has no list columns.
- Builder cards show warnings as a ⚠ you point at; a new button starts with no name.
- A new User form says where to set the first password. Form scripts get `baobab.reload()`.
- A published workflow's tables can no longer be changed in place, from the form or REST; duplicate it instead. A
  duplicate of a published, disabled or shipped workflow opens as a draft, and Publish says which live version it
  replaces and that waiting requests stay on it. The Workflows home leaves out retired versions.
- A step whose role has emptied (everyone left or was disabled) now shows under **Nobody can decide**: "all" or a
  share of nobody needs one person, not none.
- The builder offers one person by email, for **Who decides** and for **If overdue, also ask**; the form already did.
- Delegations get a title such as "Rudo Moyo for Kuda Dube", shown in lists. Link pickers and record titles use a
  person's Display Name before their email.
- An unnamed new button reads "A new button: give it a name and choose the step it goes to."
- **Worth checking** warns when only the roles that design a document may create its records.
- Naming one person for overdue work saves again (a User link's record id was looked up as a name).
- **Start in builder** on a duplicate opens it in the builder as it is, instead of asking to start from scratch.
- App Home lists show dates as "30 Dec 2026". A form whose designer named no button saves with **Save**, not Submit.

- Workflow fixes from a full review:
  - a record that did not match "applies when" can no longer be edited into an approved state; it starts the workflow
    when an edit makes it match, and its state is never set by hand;
  - records an app's hook saves while a workflow moves another record start their own workflow and keep their locks;
  - an edited Desk copy of a shipped workflow stays published instead of being replaced by the shipped file;
  - switching a JSON workflow whose draft anyone may submit to the guided editor is refused instead of narrowing who
    may submit;
  - deleting a step in the builder passes its lines on only to its forward step, never to a rejection;
  - Desk no longer acts on the previous record after a quick switch between records, and workflow buttons work when
    Desk is opened over plain HTTP by address;
  - a failing overdue or reminder is tried on two more runs, then left and logged, and the timer no longer deadlocks
    with someone deciding at the same moment;
  - a request key belongs to the person who sent it, so equal keys from two people are both counted;
  - reminders go only to people who have not decided, never the maker;
  - deleting a draft removes its workflow, so it no longer crowds the Requests page;
  - the route preview needs read access to the document.

- The Task app ships two example workflow rules in Java: a check that refuses Submit without sensible hours, and a
  condition that sends days over 10 hours to Overtime Review.
- A workflow set up wrongly, such as a role with nobody in it, answers 409 with a message that names the problem,
  instead of a hidden server error. An app rule that throws is named in the message; its details stay in the log.
- One uploaded file can be shared to read with a user or role, without its record, from its form in Desk or
  `POST /api/shares/File/{fileId}`.
- Files can be kept in any store: `BaobabFileStorageProvider` moved to `baobab-core` (`com.baobab.core.files`) with a
  `delete`, `baobab.files.storage-provider` picks the store for new uploads, and a deleted file's content is removed
  from its store. **Breaking for Java apps:** the provider's request and result types are now
  `BaobabFileStorageProvider.StorageRequest` and `StoredFile`, and the request carries `size` and `content`.

### Security

- Desk's pages carry a Content Security Policy (scripts only from Desk, no inline scripts, data only from this server,
  no framing by other sites), set with `baobab.security.desk-content-security-policy`. Form scripts that call another
  server directly need that server added to `connect-src`.

### Finding work in workflows

- **My approvals** can be searched by title or number and narrowed to one document, one of its steps, or overdue
  requests. Each request shows up to three of its document's list columns, such as the amount, that you may see.
  REST: `/api/workflow/pending` takes `state` and `q`; each task has `summary`. Java: `Pending.at(..)`, `matching(..)`.
- **Requests in progress** lists, for people who manage workflows, open requests that are on hold, overdue, back with
  the person who started them, or that nobody in their groups can still decide. Java: `Baobab.workflow().requests(..)`;
  REST: `GET /api/workflow/requests`. The assistant can answer "what is stuck?" from it.
- **Breaking (Java):** `BaobabWorkflows.Task` has a new `summary` component, and `BaobabWorkflows` a new `requests` method
  for any app that implements it.

### More of a workflow in the guided editor, and safer reassignment

- **Breaking (workflow files):** every final state must say how it ends, `"outcome": "approved"` or `"rejected"`.
  Baobab no longer guesses from the name, so a step called Denied can no longer end as approved. Publishing a file
  without it is refused with the step named. Versions already published keep working for the records running on them.
- The guided editor and the visual builder now cover what needed JSON before: **Ends as** on end steps, **Only those
  responsible** (a scope rule) on approver lines, up to three conditions on a button, an app rule as a button's
  condition, and **Before moving, check**. Rules show by the `label()` and `description()` their developer gives;
  `GET /api/workflow/editor/options` returns them as `rule_help`.
- **Reassign** now gives the person one place in a chosen group (**Counts toward**) instead of letting them complete
  the whole step alone. A committee that needs everyone still needs as many approvals, and other groups still decide.
  Java: `Act.to(email).toward(group)`; REST: `"group"`. Escalation still lets its pool decide alone, and the docs say so.
- A repeated `Idempotency-Key` must match the first request's step and reason, as well as its record and action.
  The list form of `actMany` now checks `Act.expectedStep()` for every record.
- A step lists at most 10 approver lines. Decisions behind My approvals are read in full, page by page.

### Platform
- **Workflow fixes for large and failing cases.** My approvals keeps reading open steps until the page is full (up to 5,000 per request), so old steps you can no longer act on never hide newer ones; `GET /api/workflow/pending/count` returns `{"count", "more"}` and the badge shows "500+". A reminder or overdue action that fails is tried again on the next run instead of being lost. A step reads all its decisions, so a group of up to 1,000 who must all approve can finish. The rule that one person cannot approve two levels reads the current revision directly. Checking a role's size reads at most 1,001 members. Approve many (`POST /api/workflow/actions`) takes `steps` (name → the step from `/pending`) and skips records that moved on; Hold, Release and Reassign are refused in bulk; each task in `/pending` carries its `step` and `approve` button. An `Idempotency-Key` reused for another record or action is refused, and a repeat returns the first result. Moves that share a button must agree on asking for a reason. **Breaking (Java):** `BaobabWorkflows.pendingCount()` returns `Count`, and `actMany` takes a map of names to steps (the list form remains).
- **Safer workflow editing.** **Try it** tries the builder's tables as they are on screen and saves nothing (`POST /api/workflow/editor/try`); number fields are read as numbers and other values stay as typed. Leaving the builder with unsaved changes asks first, and Undo back to the saved workflow clears **Unsaved changes**. My approvals says when it could not load instead of "Nothing waiting for you", stops at 100 selected, and bulk-presses the workflow's own approve button. The Approval panel explains when every group looks complete but one person counted in two groups. A `then: "back_to_returner"` on a move that does not send the request back is flagged. On a document with a workflow, the form's own button reads **Save**. Lists leave out a random id column when other columns name the record, and a form's heading shows the record's title instead of its id.
- **Plainer workflow tables.** The Steps, Approvers and Moves tables each have their own described section, and their row dialogs group settings under short headings, with optional ones folded away: a step's **Time limit (optional)**, a move's **Who sees this button**, **Only when**, **After a return** and **Hint**. Labels say what they do: **Request is at** and **Request moves to** instead of From and To, **Ask for a reason**, **Only the person who started the request**, **Hint for this step**, and operators in words ("is more than"). **If overdue, also ask** can name one person (**Or one person**) as well as a group. A late step is always recorded, so late approvers can be listed from Workflow Step and Workflow Action.
- **Pick an approver by kind first.** **Approved by** (and **If overdue, also ask**) picks Role, Person, Field on the request, Manager or App rule, then shows only that list. **Start in builder** on a new Workflow asks for a name, the document and who approves, saves a starter draft and opens it in the builder. Shipped workflow definitions show indented in the form's code editor.
- **Bend a builder line by dragging it.** Any part of a line, or its label, can be dragged to bend it there; **Straighten the line** removes the bends.
- Table row dialogs show each column's description, conditions and sections from the child document's form, for every app: a form's table now gets its columns from the child form in `GET /api/core/document/{document}/form-runtime` (`table_fields`), unless it lists them itself.
- **Clearer workflow step settings.** In the guided editor and the builder, **Due in** and **Remind before due** are picked from plain times ("4 hours", "3 days", "1 week"; workflow files also take `1w`), **How many must approve** from a list, **If overdue, press** from the review steps' own buttons, and **If overdue, also ask** from the same people as approvers; **Approvers may change** says what it does. Times sent over REST as `3d` are still accepted.
- **Workflows in plain words, and warnings apart from errors.** A workflow's Route now reads as short sentences: what each step waits for, and for each button who presses it and where the request goes ("When an approver presses Reject, giving a reason, it ends as Rejected"). Things that are allowed but probably mistakes (a step nothing leads to, a review with no way to reject, a reject without a reason, a review with no due time) are listed as **Worth checking** and never block publishing. The form, the visual builder and the assistant show the same words; `POST /api/workflow/editor/compile` returns them as `words` and `warnings`. [Workflows](docs/build/workflows.mdx#make-a-workflow-in-desk)
- **Visual workflow builder.** **Builder** on a Workflow record opens it as a diagram laid out top to bottom: cards with who approves, and a line for every button (with its condition), coloured by what it does and moving in the direction a request goes. Cards can be dragged (saved on drafts; **Tidy up** resets them). On a guided draft, click a card to edit it in a resizable side panel, press **+** to add a step or a button, drag between cards to add a button, click a line to edit or delete it, bend it or move its ends (onto another card to send the button there), undo or redo changes, and find your way with a minimap; it saves the same Steps, Approvers and Moves tables, and problems show as you work. **Try it** lights the path. Shipped, published and JSON workflows open read-only. New `POST /api/workflow/editor/compile` compiles unsaved tables (or reads a definition) and returns each move's meaning; form scripts get `baobab.go_to(path)`. Desk draws the canvas with Foblex Flow (MIT). [Workflows](docs/build/workflows.mdx#visual-builder)
- **Workflow helpers for form scripts and portals, and a Workflows home.** A form script reads `frm.metadata.workflow_status` and runs `frm.on('workflow', …)` each time it loads, for example to hide a field from people outside a group at one state. `@baobab/web` gains `workflowStatus`, `workflowAct`, `workflowJourney`, `workflowPreview`, `workflowPending` and `workflowDecided`. **Settings › Workflows** now opens a Workflows home (id `workflows`) with shortcuts, counts and lists for workflows, approvals and delegations, arranged like any App Home. The Hold, Reassign and reason dialogs no longer carry explanations under the reason box. [Workflows](docs/build/workflows.mdx#form-scripts)
- **Workflow deadlines, holds, reassignment, delegation and approval by a superior.** A review state can remind its approvers before it is due (`remind_before`) and, once overdue (`on_overdue`), tell more people, escalate to another role, person or the maker's manager who may then decide alone, or return or reject on its own; never approve. Baobab checks every five minutes, once per step even with several servers. People who manage a document's workflows can Hold (with a reason; the due time stops), Release and Reassign a review step, in Desk, through `act` in Java and REST, and through the assistant. Workflow Delegation lets someone decide another person's approvals between two dates, recorded as acting for them, from **Delegate my approvals** on My approvals. A new approver kind, `manager`, asks the maker's (or a named person's) superior: the user's new **Reports To**, or an app's `WorkflowSuperiors` bean. Each move sends a notification event (`baobab.workflow.waiting`, `returned`, `approved`, `rejected`, `reminder`, `overdue`, `escalated`, `held`). The guided editor gets Remind before, If overdue pass to, If overdue press, Manager choices and Only the maker. The Approval panel shows holds, reminders, escalations and "Ann for Bob". [Workflows](docs/build/workflows.mdx#deadlines)
- **Guided workflow editor.** Settings › Workflows builds a workflow from Steps, Approvers and Moves tables instead of JSON: approvers by role, person, field or app rule with 1, n, all or a share, combined as all or any; moves with an optional condition, a required reason and where a return goes. The server writes them as the same JSON an app ships, which stays what is published and versioned, and shows the route in words. A JSON editor remains for nesting, scopes, app checks and rule conditions; switching back fills the tables or names what needs JSON. Steps, roles, fields and app rules are picked from lists; **Try it** shows the path a record with given values would take; the route shows as a list of steps and buttons; the JSON editor shows only in JSON mode; a Help section explains the tables. `GET /api/workflow/editor/options` and `POST /api/workflow/editor/{name}/try` serve the same over REST, and the assistant can draft a workflow from a conversation, after you confirm, without publishing it. Workflows sits under Settings in the sidebar. [Workflows](docs/build/workflows.mdx#make-a-workflow-in-desk)
- Desk: Activity, Comments and Approval entries share one layout (avatar, name, action, time), and the Activity panel has a close button.

- **Workflows and approvals.** An app ships a workflow file in `baobab/workflows/` that routes a document through draft, review, corrections and final states. Approvers are roles, people, a field or an app rule, counted as one, a number such as 2 of a committee, everyone, or a share, combined with `all_of` and `any_of`; one rejection ends a step unless `reject_at` says otherwise. Routes take conditions on the record; returns go back for a question or for corrections, and a resubmission starts a new revision with the old decisions kept. The maker never approves, one person never approves two levels, and fields lock in review. A document with a workflow always records field changes and views. The server refuses to start on a wrong file and lists every problem. `Baobab.workflow()` and `/api/workflow` give status, actions with an idempotency key, the journey, a route preview, My approvals, the caller's own decisions and approve-many; hooks get `WORKFLOW_TRANSITION` and `WORKFLOW_TRANSITIONED`; errors are `BB-70` to `BB-74`. Desk shows the state and the buttons on the form, an Approval panel beside Activity with who it waits for and every decision, and My approvals with a count in the sidebar, your latest decisions and a full history; the assistant can explain a workflow or a record and act after you confirm. The Task app's Timesheet now goes through a project lead, and Task's home links to My approvals and lists timesheets awaiting approval. `runtime_metadata.workflow` in form settings says whether a document has one. [Workflows](docs/build/workflows.mdx)
- A workflow adds its state field to the document itself, kept in the record's JSON data so no table changes, and shows it in a locked Approval section at the top of the form; the form builder cannot move or remove it, and design saves leave it out of the app's files. Fields a review state opens can be changed only by that step's reviewers, who get edit access to the record for it. The Approval panel shows who the request waits for and each decision newest first, with the person's name, what they did, at which step, when and why; Journey decisions carry the person's display name (`name`). `GET /api/core/document` marks document types a workflow governs with `workflow: true`.
- Desk's Activity and Assistant panels can be widened by dragging their left edge, up to 70% of the window; the width is kept per panel in the browser. Double-click the edge to reset it.
- Version history no longer records a number as changed when only its form differs, such as 2 and 2.0.
- Workflows can be made in Desk on a running Baobab, on any app's document, as Workflow records: save a Draft, then press Publish; it is checked in full; Disable and Enable switch it off and on and refused with every problem, naming any Java rule the server lacks. One workflow is published per document in a workspace; publishing another is refused until the current one, shipped or not, is Disabled. Published versions never change and only drafts can be deleted. Setting one up needs the `workflow` action on the document, and the document's new **Allow workflows** setting (default: app documents yes, framework documents no).
- **Changed:** Workflow records can be created and changed through Desk and `/api/document/Workflow`, within those rules. Their status gains Draft and Disabled.
- An Approval button and side panel on records in a workflow, beside Activity and Assistant, replaces the journey section above the form. It opens on its own when the record waits for you.
- **Changed:** the Workflow Action record's `next_state` is optional, and it gains the step, round, revision, decision, reason and time of each decision.
- **Changed:** `runtime_metadata` in `GET /api/core/document/{document}/form-runtime`, and a web page's `metadata`, no longer repeat the caller's permissions for every app and document. Read them once from `GET /api/system/status` (`security.modules`, `security.documents`). Scripts are unaffected: Desk still gives `frm.metadata.permissions` and `metadata.baobab.permissions`. Lists read `GET /api/core/document/{document}/field-types` instead of the whole form design, so people without design rights also see checkboxes and attachments shown properly. [Document API](docs/build/document-api.mdx)
- Desk fetches what a screen shows. Home and app homes list documents from `GET /api/core/document` instead of every full definition; list link titles come from `GET /api/core/document/{document}/titles` in one request per type instead of whole linked records; forms ask `GET /api/notifications/access` instead of the delivery catalogue; an app's document counts load only when its documents view opens. List pages ask for the shown columns (`fields`) and title only the shown link columns, falling back to whole rows when a column is not stored; an app home asks for its own documents with `?module=`. [Document API](docs/build/document-api.mdx)
- Lists show the most recently changed records first, so a record you just saved is at the top of Desk's list. REST, `Baobab` list calls and the assistant follow the same default; a chosen sort still wins. [Document API](docs/build/document-api.mdx)
- A portal Baobab serves stays signed in across reloads and new tabs: `new BaobabApi(tenant, baseUrl, { session: 'cookie' })` signs in with Desk's HttpOnly session cookie and `api.resume()` carries it on. The Task portal uses it. Portals on another site keep the in-memory token. [Portals](docs/build/portals.mdx)
- A project whose `baobab.json` was written by hand gets the Maven wrapper the first time a command runs in it; before, only a project made through the prompt had it, so its apps did not build.

## 0.3.0 - 2026-12-19

### Platform

- Develop apps without cloning Baobab, in a **project**: a folder with `baobab.json` (`{"baobab": "0.3.0"}`), your apps and the Maven wrapper. The runtime download now carries the `baobab` command (`bin/baobab`, `bin\baobab.cmd`), the Maven wrapper, and the portal packages with the Angular CLI version they are made with. In an empty folder, `baobab up`, `app create` and `app install` offer to make it a project. Every command runs the version the project pins, downloading it once into `~/.baobab/runtimes` and checking its checksum. Apps build against that version on JitPack, and portals link a copy of its packages in `.baobab/packages`. Change the version in `baobab.json` and run `baobab up` to move: it backs up first. [Develop apps in a project](docs/operate/runtime.mdx#develop-apps-in-a-project)
- `baobab.runtime.desk-path` accepts an absolute folder outside the workspace; a relative one must still stay inside it.
- `baobab app build APP` writes one package per app for servers: its code, its built portals and the libraries it brings beyond Baobab's. Its `baobab-app.json` records `baobab_version`, the Baobab version it was built with. That is information, not a limit: a server on a later version installs it and says how the versions differ. [Install apps](docs/operate/runtime.mdx#install-apps)
- The runtime download is a **server folder**, and its `bin/baobab` works there: `app install PACKAGE.zip` (with the server stopped; replaces an earlier version and puts it back if the install fails), `app uninstall`, `app list`, `status`, `logs`, `backup` and `restore`, using the database settings the server uses. On a server, a library an app brings in another version than Baobab's or another app's is a warning; while developing it is still refused.
- `baobab upgrade RUNTIME_ZIP` moves a server folder to a newer runtime download with the server stopped: it checks the checksum, refuses an older version, backs up, carries the apps, data and settings across, and keeps the old folder as `<name>-<old version>`. The folder's path stays the same, so services need no change. [Upgrade](docs/operate/runtime.mdx#upgrade)
- `baobab build --layout DIR` puts each app's libraries in the app's own `lib/` folder and writes `.baobab/installed-apps.json`, as an installed package does.
- **Breaking for portals:** `@baobab/portal-sdk` and `@baobab/ui` are one package, `@baobab/web`: the API client and the styles. Import `BaobabApi` from `@baobab/web` and styles from `@baobab/web/tokens.css`, `components.css`, `tailwind-theme.css` and `vant-flow.css`, and depend on `sdk/typescript/web` instead of the two old folders. `@baobab/ui-angular` keeps its name.

## 0.2.0 - 2026-12-19

### Platform

- Each release has a runtime download, `baobab-runtime-<version>.zip`, with a checksum: the server with Desk built in, run with Java 25 on Linux, macOS or Windows through `bin/baobab-server` or `bin\baobab-server.cmd`. `baobab build --layout DIR` writes the same folder from a clone, with its apps. Paths inside are relative, so the folder can be moved. The live settings are in `config/baobab.properties`, which the Docker image uses too. [Run the runtime download](docs/operate/runtime.mdx)
- The Docker image no longer fails to start with "Document AiConversation is defined twice" when it has apps. It is now laid out by `baobab build --layout DIR`, which leaves out libraries the framework already has, as `baobab up` does. New apps, Task and the Java bot example declare `baobab-core` as `provided`.
- The framework's Java packages are on JitPack, built from each release tag: `baobab-parent`, `baobab-core` and `baobab-rpa-sdk` (group `com.github.DonnC.baobab`, version = the tag). Apps can build without a Baobab clone. [Build without a clone](docs/build/documents.mdx#build-without-a-baobab-clone)
- App version ranges in `dependencies` (`"customer >=0.2.0,<1.0.0"`) are now checked when the server starts, not only by the command line. A server whose apps need versions that are not installed refuses to start and names them.

- **Breaking: the `baobab` command is written in Java, and the Python one is gone.** Run it as `baobab-cli/bin/baobab`, or link that file into your PATH; it needs only the JDK 25 the server needs. Commands:
  - `up` builds only what changed, app portals included, and starts; `--watch` rebuilds and restarts on changes; `--desk-dev` runs Desk's dev server for working on Desk itself. Without it, the server serves Desk at `http://127.0.0.1:8080/desk-ui/login`. `build` builds without starting. `down`, `status` and `doctor`.
  - `logs [APP]` shows the server's log, or one app's entries, with `-f` to follow, `-l` for a level and `--desk` for Desk's dev server. Stack traces stay with their entry.
  - `app list`, `create`, `install` (a git URL, folder, zip or name), `uninstall` and `export-data`.
  - `document export`, `document import` (was `apply`) and `document check` (was `drift`).
  - `portal create APP NAME` and `portal dev APP NAME`.
  - `backup` and `restore`, for H2 and PostgreSQL. Restore changes the database, uploaded files and site keys together or not at all.
  - Tab completion (`source <(baobab generate-completion)`), `baobab help COMMAND`, suggestions for mistyped commands, `--debug` for the full error, and `BAOBAB_URL` and `BAOBAB_TENANT` as defaults.
- **Breaking: removed with the Python command:** `setup` and `dev` (now `up` and `up --watch`), `start`, `stop` and `restart`, the Linux installer, the `release`, `site` and `runtime` commands and guarded upgrades, `app enable`, `delete`, `update` and `sample-data` (`app install APP --sample-data` loads samples), the other `portal` commands (`up` builds portals), `import` (use Desk or `/api/imports`), `notify`, `auth configure-ad`, `rpa` (bots register through the SDKs' `Client.register`), and `test`, including the load tests. Servers run the [Docker image](docs/operate/docker.mdx), which is built with the new command.
- `baobab.runtime.desk-path` serves a built Desk from a folder.
- Portal addresses that belong to the server (`sso`, `oauth2`, `connect`, `userinfo`, `mcp` and the rest) are one list in core, `BaobabConstants.RESERVED_ADDRESSES`, which the server and the command share.
- Fixed: a server whose installed app had changed, such as a new version or author, could fail to start with "InstalledApp was changed since it was loaded".
- `baobab app create` asks for the author's name and email, suggesting your git ones, and stores them in `baobab-app.json` as `author` and `author_email`. Installed App shows both. `baobab release app` refuses an app without an author.
- Automation checks permissions instead of role names: `read` on Automation Run to see runs, and its new `operate` action to start and control them. Any role can hold them. Automation Viewer and Automation Operator keep what they could do.
- `@BaobabActions(document = "...")` declares actions for a document without a service of its own.
- Lists can be filtered by `id`, so the Users page shows the names of people's roles.
- **Breaking: the server needs Java 25.** Install JDK 25 before upgrading, or set `JAVA_HOME` to one. Apps need it too. The SDK for external bots still works with Java 17.
- Baobab runs on Spring Boot 4.2, Spring Framework 7.1, Spring Security 7.2, Jackson 3.3 and Liquibase 5.
- **Breaking for apps: Jackson 3.** Java code that uses Jackson directly imports `tools.jackson.databind` instead of `com.fasterxml.jackson.databind`; annotations stay in `com.fasterxml.jackson.annotation`. Its exceptions are unchecked (`JacksonException`), and `asText()`, `asInt()` and the like refuse a value of another type, so pass a default, such as `asText("")`. `BaobabJsonUtils` keeps its methods. JSON sent and stored by Baobab keeps its format.
- Apps built for an earlier version must be rebuilt against this one.
- **Breaking for portals on Tailwind CSS 3:** `@baobab/ui` supports Tailwind CSS 4 only. Replace `tailwind-preset.cjs` with `@import "@baobab/ui/tailwind-theme.css"`. Desk uses Tailwind CSS 4 too.
- Requests, asynchronous hooks, notifications and audit writes run on virtual threads, so waiting on a database or another system no longer holds a platform thread.
- The workspace, user and permissions of the running work are one immutable `BaobabExecution`, bound for as long as the work runs. `BaobabExecution.capture()` carries it to a thread of your own. **Breaking for apps:** `BaobabLocal.setContext`, `BaobabSecurityContextHolder.set` and `AuditExecutionContext.open` and `restore` are gone; use `TenantContext.runAs` or `BaobabExecution`.
- A request or job takes a database connection when it first uses the database, not when its transaction starts.
- Apps can use a `RestClient.Builder` with timeouts, `@Retryable` and `@ConcurrencyLimit` on their beans, and Spring's fluent `JdbcClient`. [Call another system](docs/build/integrations.mdx#call-another-system)
- App endpoints can have versions, chosen with the `X-Baobab-Api-Version` header. [Version your endpoints](docs/build/integrations.mdx#version-your-endpoints)
- Jobs, asynchronous hooks and notification sends can be traced with OpenTelemetry, by adding Spring Boot's starter to an app. Baobab ships OkHttp 5 for it. [Tracing](docs/operate/configuration.mdx#tracing)
- `Baobab` and the main types apps implement state which values can be missing (JSpecify), so editors warn about them.
- **Breaking for API clients: error codes are short.** `BB-32` replaces `ERR-RES-007`, and so on; `reason` says the same in words, such as `CHANGED`. Every code has a meaning and advice, at `GET /api/error-codes` and in Desk's search. Apps give their rules codes of their own, such as `LOAN-10`. [Error codes](docs/build/document-api.mdx#error-codes)
- Requests and job runs have a reference of six characters, such as `7K4M2Q`, instead of a UUID, and a failure keeps one of its own (`ISS-`) each time it happens. Errors carry `reference`; `GET /api/trace` and `Baobab.trace()` find what was recorded. A refused request's activity holds its error code in `reason_code`, not `HTTP_409`.
- **Timelines**: everything recorded for a person or a record, in order, with the values before and after. `Baobab.activity().timeline()` and `GET /api/activity/timeline` give it, also as CSV. It needs the new `replay` action on Audit Event, and looking is recorded. [Replay what happened](docs/build/activity-audit.mdx#replay-what-happened)
- **Events of your own**: `Baobab.activity().record("loan.submitted", loan)` records a step of an app, and `latest(loan, "loan.*")` tells where a record is. [Record your own events](docs/build/activity-audit.mdx#record-your-own-events)
- A document type with **Track Views** records who opens its records. `baobab.audit.track-views` does it for types you do not design. Off by default.
- `baobab.audit.with-transaction=true` saves activity together with the change it describes, instead of just after it.
- A missing record, document type or page, and a page or list someone may not open, answer with the same error body as everything else. Some had an empty one.
- A hook that refuses a save with a permission, conflict or app error answers with that error. Only validation errors did; the rest became a server error.
- Failed runs of the same job count as one exception instead of one each.
- **Breaking:** saving a document refuses a Select or MultiSelect value that is not one of the field's options, also in table rows. Only imports did. Records keep values they already have, and fields whose options a form script sets are checked by the form only.
- AI Settings lists every provider the server has, so one added by an app can be chosen.
- A wrong HTTP method or content type answers `405` or `415` instead of a server error.
- **Breaking for API clients: errors are Spring's `ProblemDetail`** (`application/problem+json`). The text is in `detail` instead of `message`, and `title` and `instance` replace `error` and `path`. `code`, `status` and `timestamp` stay. Every endpoint answers this way, sign-in included. [Errors](docs/build/document-api.mdx#errors)
- **Caches are Spring's, held by Caffeine.** Apps can use `@Cacheable` and the related annotations; entries are kept apart by workspace. **Breaking for apps:** `Baobab.cache()` gives Spring `Cache` objects with `workspace(name)` and `shared(name)` instead of `region(...)`. [Cache](docs/operate/configuration.mdx#cache)
- **Sign-in sessions are Spring Session's**, kept in the database: a restart signs nobody out and several servers share them without any setting. `baobab.security.sessions.storage`, `ttl-seconds`, `max-lifetime-seconds` and `capacity` are gone; set `spring.session.timeout` and `baobab.security.sessions.max-lifetime`. Everyone signs in once more after the upgrade. [Sessions](docs/build/security.mdx#sessions-and-sign-in-limits)
- **Breaking for clients that use the session cookie:** a request that changes data repeats the `XSRF-TOKEN` cookie in an `X-XSRF-TOKEN` header. Clients that send a token are not affected.
- **Sign in with Baobab**: other systems and portals can send people to Baobab to sign in, with OpenID Connect, on a page you brand. Add them under **Connected Apps**; **Connect** on the form gives the values and code to paste. [Sign in with Baobab](docs/build/single-sign-on.mdx)
- **The assistant runs on Spring AI 2.1.** Baobab keeps its approvals, limits, guardrails and audit around it. Apps get the workspace's model with `Baobab.ai()`, and can offer a bean's `@Tool` methods with `@BaobabAiTools`. [Assistant](docs/build/assistant.mdx)
- **Breaking for apps with their own assistant provider:** `BaobabAiProvider` returns a Spring AI `ChatModel` instead of answering requests itself, and `BaobabAiMessage`, `BaobabAiRequest` and `BaobabAiResponse` are gone. `BaobabAiTool` beans keep working.
- The assistant uses OpenAI's Responses API, so reasoning models can think and use tools in the same answer. When one reply asks several questions, nothing runs until all are answered.
- Other AI clients can use the assistant's tools over the Model Context Protocol at `/mcp`, as the signed-in caller. Off until `spring.ai.mcp.server.enabled`. [Other AI clients](docs/build/assistant.mdx#other-ai-clients)
- A new password ends the user's other sessions.
- `baobab.security.allowed-origins` lets pages on other sites call the API with a token.
- The SDK for external bots uses Jackson 2.23.
- Packaged servers use compact object headers, which makes objects on the Java heap smaller.
- **Breaking for source builds: Node.js 22.22.3+, 24.15+ or 26+.** Desk and the Task portal are on Angular 22, and Desk uses vant-flow 6. Packaged installations do not need Node. Run `baobab setup` (or `npm ci` in `desk`) once in an existing clone.
- `baobab portal create` scaffolds an Angular 22 portal, and `baobab portal test` runs its Vitest tests as well as the Karma tests of existing portals.
- Updating an app or the framework on a PostgreSQL server accepts what a release normally changes: the installed version, migration records, scheduled jobs, new role actions, and form scripts and pages nobody edited. It refused even a new version number. Lost records, edited scripts and permissions are still protected. (#55)
- A page an app ships is updated by later versions of the app again, as long as nobody edited it. After the second start it was taken for an edited page and kept as it was.
- Installing an app on a PostgreSQL server no longer stops at the data check because the app's permissions moved an internal counter.
- A clone builds cleanly after a framework version change: an app's collected libraries are refreshed on every build. Apps may use either Jackson 2 or 3 in the version the framework ships.

- **Docker**: `scripts/docker/up.sh` starts Baobab with PostgreSQL, with the apps you choose built into the image. [Run with Docker](docs/operate/docker.mdx) covers settings, updates and backups. It is optional, beside the Linux installer.

### Repository layout

- **The Task example shows more of the framework**: notifications for new and overdue tasks, a morning reminder job, a Complete action, an error code and an assistant tool, each where a real app would have it. Its README says where to look. The document method `activateFromDesk` is now `activate`.
- The Task portal has a page for each address, links to a single task, and refuses to overwrite someone else's newer change. It uses Baobab's components and has no styles of its own.
- **Example apps are ordinary apps.** No app is part of the framework build any more: the parent `pom.xml`, the server, its tests and the load tests name none. Install the Task example like your own apps, with `baobab app install baobab-apps/baobab-task`. `baobab setup` no longer takes `--example` or `--no-examples`, or asks about examples.
- `baobab portal e2e` works for any portal with an `e2e` script in its `package.json`, and `baobab release verify` takes the portal to check with `--portal APP/PORTAL`. `baobab portal seed-demo` is gone; a portal's script creates the records it needs.
- Desk moved from `baobab-client/` to `desk/` (Angular project `desk`, build output `desk/dist/desk/browser`), and the assistant model providers from `baobab-ai/` to `extensions/baobab-ai/`, the home for optional framework modules. Maven artifact names are unchanged. Clones need `baobab setup` (or `npm ci` in `desk`) once.

### Desk

- **App Home**: an app opens in Desk on a page of shortcuts, numbers, lists, links, text, spacers and HTML, with its documents one button away. Desk's own Home is such a page too. An app ships one in `baobab/home.page.json`, a workspace can change it for everyone, and each person can arrange their own. `Baobab.homes()` and `/api/system/apps/{app}/home` do the same for code. [App Home](docs/build/app-home.mdx)
- Numbers and lists on an App Home stay current as records change. `Baobab.realtime().changed("Task")` says so for records changed with SQL.
- **Add to home** keeps a filtered list on your home, as a number, a list or a shortcut.
- List filters understand `@me`, `@today` and `@today-7`, in Desk and in the API.
- **Shared components**: `@baobab/ui-angular` has the Angular components Desk is built from: page header, dialog, menu, confirmations and messages, status badge, date and time, avatar, empty state and icons. Portals can use them, `baobab portal create` sets them up, and `npm run ui` in `desk/` shows them all. [Use Baobab's components](docs/build/portals.mdx#use-baobabs-components)
- Desk's buttons and fields use the `bb-` classes of `@baobab/ui`, so portals and Desk match. Controls are 32 pixels high in both.
- **Notify** on a record finds people and roles as you type. `GET /api/notifications/recipients` does the search, and `POST /api/notifications` takes `role:Name` as a recipient.
- **Timeline** shows what a person did, or what happened to a record: a map of steps over time, **Play** to go through them, and filters for changes, refusals and failures. Open it from **Activity**, from a user or record, or with **Replay from here** on an event.
- **Copy and paste records and forms**: **Copy** in a record's Options, then paste on any Desk page to fill a new one. **Copy form** does the same between form builders. **No Copy** keeps a field out, and app code gets the same with `Baobab.copyValues`. The old **Copy** is now **Duplicate**. [Copy records and forms](docs/build/documents.mdx#copy-records-and-forms)
- **Highlighted text in fields**: Notification Templates and Rules mark `{{ placeholders }}` as you type. Any field can mark its own patterns. [Highlight text in a field](docs/build/documents.mdx#highlight-text-in-a-field)
- **Short error codes**: an error shows a code such as `BB-90`, and a reference to copy when people cannot fix it themselves: `BB-90 · 7K4M2Q`. Type or paste either in Desk's search. [Trace a reference](docs/build/exception-logs.mdx#trace-a-reference)
- Desk and the Task portal test with Vitest instead of Karma and Jasmine, so their unit tests need no browser.
- **Faster first load**: the sign-in page and Desk download less than half of what they did (170 kB instead of 376 kB). Lists and forms are fetched in the background once the browser is idle, and pages fade into each other unless the device asks for less motion.
- **Keyboard use**: record and account menus, tabs and search work with the arrow keys, Enter and Escape, and screen readers announce them. Confirmations take focus and give it back.
- Desk and the Task portal run without zone.js: Angular updates only what changed, and there is less to download.
- Activity shows who changed a document's design and what: its fields, naming and settings, such as **Track views**.
- The demo developer of a local clone keeps its password when its API credentials are replaced.
- Creating a document and its settings let you choose how records are named: a random ID, the value of a field, a numbered series or a number, with an example of the name. A field used in the name is added to a new document, and the name follows a field you rename. A design whose names need a missing field is refused. **Track views** is on both.
- A scheduled job says in words when it runs, such as `Every day at 02:45 (server time)`.
- The search of a child table is above the table and always open.
- On an installed server, signing in with a first-time or reset password opens the page to choose a new one. It said "Sign-in is unavailable" instead.
- A Link column in a child table row finds records to pick, like Link fields elsewhere. (#51)
- Signing out, or signing in as someone else, forgets the forms, documents, drafts and Link search results the last person loaded in that browser tab.
- Child tables span the full form width and show 10 rows a page with a `‹ 3 / 50 ›` pager, the row total and a row search; short tables look as before. A field can opt out in the form builder (Paginate Rows).

### Documents

- **`baobab document drift`** says where the database differs from the document definitions: missing or extra columns, wrong types, indexes, links and unused tables. Apps use `Baobab.schema().differences()`, or `GET /api/system/schema`. [Check the database](docs/build/schema-changes.mdx#check-the-database)
- **Breaking:** a save without a value for a required field is refused, from REST and code as well as forms and imports, also in table rows. Records where it was already empty can still be saved. Fields the form hides or shows on a condition are checked by the form only.
- Lists take `search` text, the fields to look in with `search_in`, and `count=false` to leave out the total. [Lists](docs/build/document-api.mdx#lists-filters-sort-and-total)
- **Link search is lighter**: one search when typing pauses, instead of up to eight queries for every letter.
- The form builder says when a unique field still waits for its index because records share a value.
- A guide to [changing documents that hold data](docs/build/schema-changes.mdx).
- **Fill a field from a link**: `fetch_from`, or **Fill From** in the form builder, copies a value from the linked record, in the form and on save, in child tables too. Only what the user may read is copied. [Fill a field from a link](docs/build/relations.mdx#fill-a-field-from-a-link)
- Saving a record that someone else changed since it was loaded is refused (`409`, `BB-32`) instead of overwriting their change. It applies to Java code as well as REST: a stale save throws `BaobabConflictException`. REST bodies without `version` still save. Desk forms and the Web Page editor send the version, keep your edits when a save is refused and offer to load the latest record.
- `Version` records now follow the record they describe: record scopes and field policies apply to change history everywhere it is read. Attaching a file to a saved record needs permission to edit that record.
- Saving a record writes only the child rows that were added, changed, moved or removed. The others keep their `modified_at` and `version`, and change history lists a table only when one of its rows changed, with the rows before and after. Large tables save faster. (#53)
- `Baobab.readable(type)` gives an app's own SQL the current user's limits: the record ids within their permissions, scopes and shares, the fields hidden from them, and records with field policies applied. The Task portal uses it for its totals and lists.
- App code can filter records by `id`.
- Filters in app code take values the way REST does, on every database: a linked record's id as text or UUID, a date or number as text. A value the field cannot hold is refused by name.
- The in-memory cache has a limit, 10,000 entries and 64 MB of text for each kind of data, and clears expired entries by itself. Change it with `baobab.cache.max-entries`, `baobab.cache.max-size` and `baobab.cache.ttl`. (#61)
- **Record scopes with "or"**: a scope can return `FilterCriterion.anyOf(...)` for records that several groups of people see, such as the sending and the receiving branch, in every place scopes apply. [Record scopes](docs/build/security.mdx#record-scopes)
- **Record sharing**: give one record to a user or role, to read or edit, with an optional end date, with the **Share** button on a record in Desk, `/api/shares` or `Baobab.sharing()` in app code. Roles need the new `share` action. Record scopes stay boundaries unless they opt in with `shareable(documentType)`. `Baobab.can(record, action)` checks one record. **Shared with me** in the sidebar lists what others gave you.
- **Mentions**: type `@` in a comment to name people, or a document type and then a record. People who can open the record are told in Desk and by email when an email channel is set up; Desk says who cannot, and offers to share it with them. `Baobab.mentions()` gives app code comments, the people picker and the same checks for its own texts; REST has `GET /api/mentions/{type}/{name}/people`.
- A form says `Unsaved` only when a field you can edit differs from the saved record: not because a client script filled an HTML field, and not after you undo an edit.
- Desk forms open read-only when you may not change the record, and offer Delete, Copy and New only when you may use them. A record or list you cannot open says so instead of loading forever, with **Retry** when another try may help. Settings pages such as Branding do the same instead of showing an empty form. (#63) Import and Design in lists follow your permissions.
- Link columns in child tables search when the form lists its own columns. So do links in a table's row editor.
- `Comment` records follow the record they are about: listing, opening or adding one needs access to that record.
- A private file attached to a record that is not saved yet opens for the person who uploaded it, whatever their record scopes and whatever form the draft id has. It follows the record once that is saved.
- Files up to 20 MB can be uploaded; the limit was 1 MB. A larger one answers `413` with the limit instead of a server error or a dropped connection. [Change the limit](docs/operate/configuration.mdx#upload-size).
- A request without a required parameter answers `400` and names it, instead of a server error.
- Fixed on PostgreSQL: marking a field Unique on a table that already has records.

### Background work

- Background jobs no longer use up the connection pool. Each running job counts as two connections; startup fits the workers into `baobab.datasource.maximum-pool-size`, keeps some for requests and warns when it lowers the configured number. The defaults are unchanged. (#58)
- A scheduled run is no longer lost when it cannot be queued: it stays due, shows `Could not be queued` and is tried again, and other schedules carry on. (#59)
- A slow notification is no longer picked up by a second worker while it is being sent, and only the server holding a delivery saves its result. (#60)

### Field types

- Date fields can default to `Today`, and Datetime fields to `Now` (or `Today` for midnight). Forms use the person's date and time; records made through REST, code or imports use the server's.
- **MultiSelect** fields store a list of values (a JSON list in `additional_data`; `List<String>` in generated classes). Lists, JSON lists and comma text are all accepted on save and import, and imports check values against the options.
- **Code** fields edit JSON, HTML, JavaScript, CSS, SQL, Python and more with highlighting and formatting; they are stored as text. Core documents use them where values are code or data: Notification Channel settings, rule conditions, Web Page template/script/styles, Client Script, and the read-only JSON and stack traces of Background Jobs, Exception Logs, Audit Events, Versions and Notifications.
- Select and MultiSelect options can carry labels: `value | Label` stores the value and shows the label. Imports and list filters read both forms.
- A save refuses Data, Select and plain Link values longer than their 255-character column and names the field, instead of failing in the database.
- Notification Rule, Template and Channel forms are grouped into sections, show labelled dropdowns (channel types, providers, events, document types and fields), use placeholders instead of help text, and hide trigger fields that do not apply. Channel settings show the chosen provider's example. Template and rule bodies are rich text editors.
- MultiSelect fields are a compact box of small tokens with a filterable checkbox menu; Code fields can be resized by dragging.
- Desk uses vant-flow 1.7.0 (MultiSelect, Code, Color and Html fields).

### Notifications (experimental)

- The Desk inbox channel type is now `system` (it was `in_app`). Code, REST calls and records that used `in_app` must use `system`.
- Fixed on PostgreSQL: notifications to roles and to users named in a field, date rules, retries and the combined status of a notification. `BaobabDB.table("User")` gives a table name ready for your own SQL on either database.
- Webhooks and HTTP gateways connect to the exact address that was checked, read at most 1 MB of an answer and give up after twice `baobab.notifications.http.timeout-seconds`. A channel can no longer set connection headers such as `Host`.
- SMTP over SSL now uses the connection and read timeouts, so a stalled mail server cannot hold up delivery.
- Every workspace starts with default templates (Background job failed, Import finished, Password changed) and rules (Welcome new users, Branding changed, API access secret set). They load once and are never overwritten.
- People are told when their password changes (`baobab.user.password_changed`, cannot be muted).
- Channel providers describe themselves to Desk with `label()`, `typeLabel()` and `settingsExample()`. `/api/notifications/options` returns providers and document types with their labels.
- FreeMarker templates accept square-bracket tags (`[#if]`), which the body editor keeps intact.
- Emails are sent in a branded layout: logo or product name in the brand colour, the subject, the message, a button to the linked document and a footer. **Settings > Email Layout** adds footer lines, turns the layout off, or replaces it with your own FreeMarker layout, with a preview. Set `baobab.notifications.site-url` so buttons and logos use full addresses.
- Notification Rule, Template and Channel, Client Script, Web Page and Role Permission forms have fuller help with examples.
- Fixed: `{{ doc.field }}` placeholders in bodies saved from the Text Editor were sent as written, because the editor stored their spaces as `&nbsp;`. Single `&nbsp;` in HTML bodies are now read as spaces, so placeholders fill and text wraps.
- Fixed: client scripts shipped by Baobab or an app now update to a new version. Saving trims a script, so an untouched copy looked edited in Desk and was kept.

- `Baobab.notify(event)` sends notifications to users, roles, a record's owner or field, or outside addresses, through the in-app inbox, email (SMTP) and webhooks. They are recorded with the change and delivered after commit, so a rollback sends nothing. `sendNow()` delivers before returning.
- Each delivery is retried with backoff and logged. **Notifications** and **Deliveries** in Desk show what was sent and why it failed; failed deliveries can be retried.
- Channels are configured in Desk under **Notification Channels**, with a test send. Apps add channel types, such as SMS or a message queue, with a `BaobabNotificationChannel` bean.
- The Desk bell is now a stored inbox with an unread count, mark read, mark all read and dismiss. New items arrive over the WebSocket as an id-only hint.
- REST: `POST /api/notifications` (needs the `send` action; `send_external` for email, webhooks or raw addresses; rate limited per user) and `/api/notifications/inbox`.
- Simple `{{ doc.field }}` templates; values are escaped in HTML and secret fields are never available.
- **Events and templates:** apps declare events with default wording as `NotificationEvent` beans; **Notification Templates** in Desk replace the wording per event and channel type. A template can use sandboxed FreeMarker for conditions and loops.
- **Notification Rules** in Desk send on new records, saves, a field changing, deletion, or some days before or after a date, with conditions and recipients such as the owner, a field, a role or a user.
- Notifications can be scheduled with `at(...)`/`after(...)` (`send_at` over REST). `DeskLinks` builds links to records, filtered lists, new records and Desk pages; only site paths and http(s) links are accepted.
- The framework notifies whoever started a background job when it fails, and whoever started an import when it finishes, linking to it.
- Channel forms have Type and Provider dropdowns and a **Send test** button.
- **HTTP gateways:** the `http` provider sends email, SMS and WhatsApp through a provider's HTTP API described in settings (URL, body with placeholders, bearer/basic/header auth, message id path). The docs include Mailtrap, form-posted SMS and WhatsApp presets. `baobab.notifications.webhook.*` settings are now `baobab.notifications.http.*`.
- **Preferences:** people mute an event or a whole channel from **Notification settings** in the bell; muted deliveries are Skipped. Events marked `asMandatory()`, and notifications sent with `mandatory()`, always arrive.
- Inbox and preference functions in the portal SDK.

### Forms and scripts

- The framework ships client scripts for its own documents, as apps do; the notification setup forms use them. A core document's script, like the document, changes only in contributor mode, also through the document API.
- Seed records can ship with the framework (`baobab/data/framework/`), loaded like apps' seed data.
- Client scripts can call any Baobab endpoint by path with `frm.call({ method: '/api/...', type: 'GET' })`.

### Single documents

- A document type can be **single**: one record per workspace, named after the type, for settings and similar. Reading it returns the saved record or its defaults; the first save creates it; it cannot be created twice, renamed or deleted. Desk opens its form directly, and the builder has a **Single** switch. In code, `Baobab.single(Type.class)`; over REST, `GET`/`PUT /api/document/<Type>/<Type>`.
- Branding and AI Settings are now single documents. The existing AI Settings record is renamed `AiSettings` on start; its history is kept.

### Passwords and backups

- `baobab backup restore` in a clone is all or nothing: a failure at any step leaves the database, uploaded files and site keys as they were. Files and keys were not put back before.
- Default accounts without a password get a random first-time password at start, logged once and kept in `.baobab/initial-passwords.txt` until changed. Signing in with it allows only a password change (`BB-14` elsewhere); the change returns a full session.
- Desk: **Change password** in the account menu, a **Choose a new password** page at first sign-in, and **Set password** on a user's page, which can ask for a new password at the next sign-in (`require_change`).
- Backups include uploaded files by default (`baobab backup create`, and the backup taken before `app uninstall` or `app delete`); `--no-files` leaves them out.
- `baobab backup restore` in a clone now replaces the database instead of failing on a non-empty one. It refuses while Baobab runs, backs up the current data first (`--no-safety-backup` skips that), and leaves the database unchanged if the load fails. Tested: uninstall Task, restore the backup taken before it, install Task again, and its records and files are back.
- New apps can define their own `@RestController` classes: the scaffold adds `spring-web` (provided).
- `baobab up` restarts a running backend when the installed apps changed since it started, and builds an app that was never built, so a new app loads without `baobab down` or a file change. (#69)
- `baobab release app` and `baobab release server` accept a folder for `--output` and name the file after the app or server and its version. (#72)
- `baobab dev` picks up apps created, installed or removed while it runs. `baobab app enable` works in a clone. `app create` says how to load the new app.
- `/actuator/health` no longer reports DOWN because of Spring's default LDAP check on servers without a directory.

### Assistant (experimental)

- **Organization Instructions** in AI Settings add workspace guidance to every chat. They cannot override the assistant's rules (such text is refused) and every change is audited.
- Chat activity and suggested values use plain words and field labels instead of tool names, file paths and fieldnames. Answers render Markdown tables.
- Agents: apps add named assistants (`BaobabAiAgent`, or many through `BaobabAiAgentCatalog`) with their own guidance and tool selection on the same engine, approvals and guardrails; a chat starts with `"agent"` and keeps it.
- Each request carries a bounded window of the conversation: the latest 60 messages, older tool results shortened, about 120,000 characters at most.
- Record chats work on new records too: the assistant sees the unsaved values, and the chat moves onto the record when it is saved (`POST /api/ai/conversations/{id}/record`).
- Users archive chats instead of deleting them (`POST /api/ai/conversations/{id}/archive`): archived chats leave their lists and cannot be continued, and are kept with their messages.
- Applied suggestions stay marked as applied. Record chats open read-only on the **Assistant** page, with a link to continue beside the record.
- The Metrics page loads again, and filters on JSON-stored fields (such as metric tags) work on H2.
- Desk uses vant-flow 1.6.1, whose `frm.set_value` fixes make **Apply to form** work after a save or reload.
- Desk has an assistant: a general chat on the new **Assistant** page (sparkles button in the top bar) and a record chat from the **Assistant** button beside **Activity** on saved records, whose suggested values **Apply to form** fills in for review.
- It knows Baobab and vant-flow from the skills and docs packaged into the server at build time, and finds an app's markdown under `baobab/knowledge/<app-id>/` without configuration.
- It runs as the signed-in user. Searching, reading and changing records, running document methods and read-only SQL (with the new `run_sql` action) each wait for the user's approval in the chat; reads can be allowed for the rest of a chat per document type. Every data action is recorded in the audit log as `ai.<tool>`. Source-code tools are offered only in developer mode.
- Administrators configure it in **AI Settings**: provider, model, base URL, sealed API key, effort, tool and token limits, and fields to hide. **Check connection** opens a dialog listing the models the key can reach. `baobab.ai.*` (or `BAOBAB_AI_*`) can turn it off for the site or supply the key.
- Providers, in the new `baobab-ai` module: Anthropic and any OpenAI-compatible server, such as OpenAI, Google Gemini or Ollama. Apps can add providers and tools as Spring beans (`BaobabAiProvider`, `BaobabAiTool`).
- Guardrails enforced by the server: no changes to framework documents or system fields, only document methods marked `@BaobabMethod(assistant = true)`, repeated calls stop the answer, and replies that repeat the instructions are withheld. Blocked, suspicious, repeated and leaked attempts are recorded as `SECURITY` audit events (`ai.blocked`, `ai.suspicious`, `ai.repeated_action`, `ai.repeated_denial`, `ai.instructions_leak`). App code that calls outside systems can refuse during assistant calls with `BaobabAiExecution.refuse(...)`.
- Conversations are private to their owner and read-only through the generic document API. Administrators see token usage per user, not conversation text.
- `baobab setup` installs Desk's dependencies before the server build, so the server can package the vant-flow skill.

### Document customization

- Apps add fields and sections to documents they do not own, including Baobab's own (for example HR fields on User), as one file per field under `baobab/customizations/<Document>/`. Names are `custom_<app_id>_<field>`; original fields stay locked. Custom fields get real columns, apply in app install order and reach Desk through the form runtime's `customizations`.
- `GET` and `PUT /api/core/document/{document}/customizations[/{app_id}]` read and save an app's customization in builder mode, for apps installed from source.
- Documents of apps installed as packages can no longer be designed in place outside contributor mode, and a document's own fields may not start with `custom_`.
- Typed documents read custom columns into their data map.
- Desk uses vant-flow 1.5.0: a Customize form screen, reached from the wrench on a document's list, the Users screen and Documents, adds the chosen app's fields in place while the original form and other apps' fields stay locked.
- App ids with a hyphen get custom fields with an underscore (`fvd-stock` adds `custom_fvd_stock_…`); before, such apps could not save any custom field. The customizations API returns each app's `field_prefix`.
- `baobab app uninstall` removes the app's custom columns, retired ones included, and the values it kept in other documents' JSON data. Another app whose prefix starts the same way (`hr` and `hr-extra`) keeps its fields.
- Saved customization files leave out settings at their default, such as `"hidden": false`.

### Hardening

- Desk uses vant-flow 1.6.0: form builder palette items can be clicked or added with Enter, the canvas shows fieldnames instead of internal ids, and the Customize form screen's app picker and Save sit in the builder header.
- The form builder's **Unique** switch is enforced: a save that would give a second record of the tenant the same value is refused with a message naming the field, and physical unique fields get a unique index. **Index** (`indexed`) now adds a database index. Existing duplicates hold the unique index back, with a log warning, until they are fixed.
- Saving a document design no longer adds a `db/changelog/updates/<timestamp>_sync_<document>.xml` to the app when the table already matches.
- A form's design, client script or customization change now reaches every tenant at once; before, other tenants could keep the old form for up to ten minutes.
- Link pickers also search the other text fields an option shows as its title.
- The metadata of six core fields now matches how they have always been stored (`AuditEvent.request_path`, `AuditEvent.user_agent`, `RolePermission.actions`, `RolePermission.shipped_actions`, `SystemMetric.tags`, `User.client_label`). Nothing moves.

### Secret fields

- Password fields are encrypted at rest with AES-256-GCM under a site key and never returned: records, table rows, lists and pickers show only whether a value is set. Clients keep, replace (through short-lived staged values) or clear them explicitly; server code reads them with `BaobabSecrets`. Version history records changes without values.
- Baobab creates and keeps the site key itself, in an owner-only key folder; `BAOBAB_SECRET_KEY` can supply it instead. Backups and snapshots include the key folder and restores put it back, keeping any key they replace. A server that lacks a key its database uses refuses to start. `baobab backup verify` checks a backup, including its keys, without restoring it.
- Existing plain values, including copies a type change left in retired columns, are encrypted on the next start.
- Table rows are read from their child tables when generic records load, and are no longer copied into the parent record's JSON.
- Desk uses vant-flow 1.4.0: a value typed into a Password field is staged as soon as the person leaves the field, and the form only holds the staged token until the record is saved.

### Branding

- Set the product name, brand and sidebar colours, logos, favicon, support link and "Powered by Baobab" line for a site with `baobab.branding.*`, and override them per workspace with a Branding record in Desk Settings.
- Desk applies them to the browser title, favicon, sidebar, sign-in and sign-up pages, buttons and links, choosing readable text for the brand colour. User-facing messages no longer name Baobab.
- Branding values are checked before they are saved: `#RRGGBB` colours, http(s) links and public PNG, JPEG, WebP or ICO uploads. The public `GET /api/branding` shows signed-out visitors only the site workspace's branding.
- Attachment values stored as public file links are recognised everywhere a file id is read, so record responses expand them like private files.

### Authentication and User management

- Add private AD setup in Desk, preserve TLS verification, handle domain-scoped directory paging, and apply current local permissions to linked AD sessions.

- Extend the pluggable authentication contract with optional registration, user lookup/search, verification, password and directory operations, retaining existing login providers.
- Add opt-in native AD authentication and directory sync/refetch through framework Background Jobs, with stable external identity bindings and preserved local authorization.
- Add a User management workspace with standard form editing, independent interactive/API access, and one-time API credential rotation. User email remains the primary tenant-unique identifier; phone and extension data are optional.
- Preserve persisted extension data through internal document caches; public fields remain controlled by metadata and policies.

### Activity and security audit

- Correlate authenticated requests, committed document actions and background jobs through structured, read-only Audit Events. Desk provides tenant and separately permissioned installation-security views with filters, paging and manual refresh.
- Document Activity shows the latest 20 Version field changes, receives committed-change hints over WebSockets and fetches one authorized change at a time. Older history opens in a filtered Version list. Audit metadata does not grant access to protected historical values.
- Audit and exception logging default to bounded asynchronous execution with explicit synchronous APIs. Routine successful reads are omitted from audit by default; sign-in/out and failure filters make security events easy to find. Queue saturation never runs evidence writes on the caller.
- Core inspection forms group related fields into real columns and sections; read-only controls retain their borders and spacing. Polymorphic references use native Link controls; the standard Audit Event list includes useful event columns.
- Audit retention, archival and purging remain app-owned. Custom apps can record events and use existing document services and background jobs for their own maintenance policies.

### Data import

- Templates include three sample records. Uploads support drag-and-drop, comma CSV and the first Excel sheet, with a three-record preview and visible error alerts. Task ships import test CSVs in its resources.
- Imports use the framework Background Job queue. The shared runner adds bounded workers, fair owner/tenant scheduling, resumable chunks and execution fences. CSV/XLSX parsing streams into bounded batches, with Excel shared strings spooled to disk.

- Import main records from CSV or Excel in Desk or over REST, with templates, column mapping, background checks, insert/update modes and downloadable row errors. Progress survives leaving Desk, updates preserve child rows, and cancelled imports can continue from completed-row checkpoints.

### Background jobs

- Queue app-defined work with simple overloads or options for labels, custom queues, execution budgets and record references. Jobs can return small results or references to app records and Files, and resumable work can use a shared execution context. Scheduled runs retain the same framework scheduler.
- Desk has a dedicated job list and read-only execution details with filters, paging, progress, arguments, checkpoints, results and failures.

### Security

- Jackson moves from 2.17.3 to 2.18.12 in the server and the Java RPA SDK, fixing known `jackson-databind` vulnerabilities. Spring Boot 3.3 still manages the other library versions.
- Desk's development dependencies take the available security fixes.

### Desk

- Metrics has a read-only Desk workspace with server filters, sorting, paged snapshots, timing details, manual refresh and access to the default document view.

- Exception Logs has a diagnostic list and details view with severity/source/search/date/repeat filters, paged summaries, root cause, captured context and copyable traces. Operational job/log pages use manual refresh.
- Server-managed core execution/evidence records are read-only through Desk and generic REST. Trusted Java services retain mutation access. Exception repeat reads stay fresh and structured snapshots share recursive secret masking.
- Document lists can request physical summary fields while preserving permissions and field policies. PostgreSQL date filters use the SQL dialect's JDBC conversion.

- Revamped workspaces retain a shared default document list/form route. Background Jobs exposes it for inspecting records and contributor work, with a link back to the operational view.

- Forms use vant-flow 1.2.0: a cleaner default look, compact spacing in Desk, no schema version beside the form title, labels above table fields, and open and copy buttons beside email and link values.
- Forms use vant-flow 1.3.0: long forms get section links that follow the reader, guided steps get compact progress with Back and Continue, and form columns stack in narrow panels.

## 0.1.0 - 2026-12-04 (developer preview)

The first public version, `0.1.0`. Baobab is under active development; read [capabilities and limitations](docs/reference/status.mdx) before planning a deployment.

### Project

- One version for the framework, Desk, the CLI and the SDKs, kept in `VERSION` and written everywhere by `scripts/release/set_version.py`; a test fails if any part drifts. New apps and standalone bots are scaffolded against the framework version of the checkout instead of a fixed one.
- `develop` takes new work and `main` holds tagged releases; `release/X.Y` branches carry fixes for older versions. CI runs one Linux job on pushes to `main` and pull requests into `main` and `develop`; automation, PostgreSQL, browser, load and other-OS checks are run by developers when needed.
- The README's Get started walks a first user from clone to the example apps, their sample data and what to look at in Desk.
- First setup offers two example apps, Task and the Java Playwright bot. The standalone Python Selenium project still ships in `baobab-apps/python-rpa-selenium` but is no longer offered by setup.
- Dependabot opens one grouped pull request per package type each month, plus grouped security fixes, and skips major versions.
- Fixed on Linux and Windows: an automation worker that reports the same failure twice now gets back the identical record, and framework calls from app code keep working when a test suite closes one of several application contexts.
- Old one-off smoke and automation scripts and dated load-test results were removed; the remaining scripts and the automation verification guide match the current layout.

### Building apps

- The repository root holds only the framework modules and project files. Installer scripts moved to `scripts/install/`, smoke and automation checks to `scripts/smoke/` and `scripts/automation/`, load-test notes to `docs/reference/load-testing/`, and the Python Selenium example to `baobab-apps/python-rpa-selenium`. Installer bundles keep their internal layout, so existing servers upgrade as before.
- Independent automation SDKs now live under `sdk/java/rpa` and `sdk/python/rpa`; the portal transport lives under `sdk/typescript/portal`. Java contracts and management clients have no Spring or Baobab runtime dependency. Typed automation failures retain explicit effect certainty, and workflow implementation IDs derive from one configured version.
- Reference sources are separated into the native `baobab-apps/baobab-java-rpa-playwright` app and standalone `baobab-apps/python-rpa-selenium` project. Python runs without a manager by default; optional managed execution uses operator-approved, tenant-scoped workflow registration rather than a Java wrapper. Java examples are discovered by the root Maven profile without being implicitly installed. The native example includes a disabled-by-default durable interval schedule.
- New `rpa create/register/start/status/control` CLI commands scaffold independent Java/Python projects and manage authenticated runs. Native apps can inject the shared `AutomationManager`; guarded run-data changes require a safe boundary and exact revision. Optional opaque account references allow different accounts to execute independently while the same account remains exclusive. Standalone Python snapshots and account quarantine prevent blind replay after process loss; local locks are not cross-host coordination.
- Idle dispatcher passes no longer change a run's revision, so a guarded data update succeeds against the revision an operator read. New `baobab rpa data` replaces a paused, waiting or blocked run's data from the command line, and every `baobab rpa` command reports a refused or unreachable request as a message instead of a stack trace. `baobab test automation` checks the CLI and server together on an isolated server.
- Automation runs are stored in proper tables applied through a migration changelog, instead of one JSON row per run. History, receipts, events and deliveries no longer grow inside the run, so long-running bots have no size ceiling beyond 1 MiB per value. The dispatcher looks only at runs with something due, and workers find their own bot's work through an index, so a backlog for one bot never delays another. Runs can record the run that started them and the document they work on. Tables from the experimental preview are kept, renamed with a `_legacy` suffix.
- Bot runs belong to the records they work on. Start a run about a document you can edit (`--reference Invoice/INV-001`, or the same option in the Java, Python and REST APIs) or as part of another run (`--parent`), and list them with `baobab rpa list`. Desk shows a record's runs beside its form, with pause, resume and stop for operators. Runs and bots are also read-only documents, Automation Run and Automation Bot, so lists, filters, permissions and the document API work for them, and new Automation Operator and Automation Viewer roles can see them. Operators can publish an external bot from its rpa.json on Desk's Automation page.
- Bots start themselves and each other. A bot can declare triggers: when a document is saved and comes to match (written in the save's own transaction, so it never fires for a rolled-back save and never blocks one), or on a polling schedule for matching documents. Message queues and webhooks plug in through an `AutomationIngressAdapter` interface; redelivered messages start one run. A bot can hand parts of its work to other bots, which may come from other apps or run outside Baobab, and resume when they all finish. Bots are easy to find by name, title, description, app or the documents they work on (`baobab rpa bots`, Desk, REST, Java, Python and the portal SDK), and can be started by name for their latest version. Desk offers a record's bots beside its form. `baobab test automation --desk` checks the Desk screens in a browser and `--live` runs bots against public practice sites.
- Uninstalling an app removes everything it left, so installing it again starts clean: its tables (including ones only its migrations created), its comments, files, versions, permissions, pages, number sequences and bot runs, its migration history and its stored files. A backup comes first unless `--no-backup` is given, and the command asks before it starts (`--force` in scripts). `delete` also removes the app's folder. Server installs can skip the rehearsal on a copy with `--no-rehearsal`; the record says so.
- `baobab down` stops Desk on macOS and Linux again; Angular renames its process, which hid it from the ownership check. `baobab up` names the cause when the server fails to start, and allows a moment for a just-stopped server's port to free.
- Changing a native bot step's code under the same version is accepted while no unfinished run uses it; otherwise that step waits, the server still starts, and `baobab rpa reconcile` settles uncertain runs from the command line. Bots start other bots with `start_bot`, and a step knows the document its run is about. Apps can list and create another app's documents with `Baobab.list` and `Baobab.create` without depending on its classes.
- Effects that run after a commit now run in the tenant that registered them; exception logs from automation steps were lost before.
- The example bots work with the Task app when it is installed: a native bot researches high-priority tasks on a practice site and comments its findings, and an external Python bot follows up open urgent tasks on a schedule.
- `baobab test automation --gui` shows a bot that needs a screen: a headless worker leaves its step alone, and a worker that declares `gui` fills practice forms in a visible browser.
- The server jar is always rebuilt, so a change only in the framework core reaches the server you run.
- Source-app builds now collect their runtime dependencies for installed-app loading, matching the existing compiled-release library mechanism instead of requiring server-side handwiring.

- Automation operations overview with tenant-wide counters, authenticated worker presence, explicit Java/Python/external kinds, run filters and a collapsible whole-row inspector. Python SDK helpers reuse document/File/async ExceptionLog APIs with scoped run evidence. Browser Demo now ships as optional reference source; its worker runs independently of Desk, with explicit host-process controls. First interactive clone setup offers reference apps; unattended setup selects them only with `--example`.
- New File uploads attribute ownership to the canonical authenticated user ID, not a display name; existing ownership is left unchanged. This preserves strict ownership checks for bot evidence and scoped file access.
- Installed-app configuration is discovered before Spring parses conditional beans and `@Bean` methods; automation scaffolds declare their required compile dependency. Desk automation exposes step resources, escaped operator outputs and checkpoints for live session/recovery demonstrations.
- Experimental automation orchestration, disabled by default: bounded automatic dispatch/recovery, durable sequential routing, Java/external workers, sequenced checkpoints, shared resources, pause/stop and reconciliation, expiring events/deadlines, bounded retries, independent delivery intents and interval schedules. `app create --rpa java` creates native app wiring; independent bots use `rpa create`. Artifact/version guards and permission-gated Desk management remain in place. All 39 scenario IDs have H2/PostgreSQL-mode lifecycle checks; the mock is not real PostgreSQL certification. Site documentation refresh is deferred until code acceptance.
- Documents from metadata. Describe a document and its fields; Baobab generates Java models and Liquibase migrations and serves a REST API for it. Child tables, links between documents, naming series and change history for tracked documents are included.
- Services and lifecycle hooks run on every save, from Desk, a portal or an API client. Hooks can run synchronously or asynchronously; failures are recorded in `ExceptionLog`.
- Edit conflicts are detected: a `PUT` that sends the `version` it loaded receives `409 Conflict` instead of overwriting a newer save.
- Background jobs (`@BaobabJob`) and scheduled jobs (`@BaobabJob(schedule = "@daily")`), each visible in Desk with its last run, status and errors. Several servers can share a database and run the worker and scheduler; each job runs once.
- Apps are their own git repositories in `baobab-apps/`, can depend on each other with version constraints, and can ship their own Angular (or any SPA) portal served by the framework.
- Data access for app code: the document API applies hooks, validation and history; read-only raw SQL is available for reports and joins, tenant-scoped by default. See [persistence](docs/build/persistence.mdx) for when to use which.
- Framework metrics are published through Spring Boot Actuator and Micrometer.

### Desk

- An Angular workspace with list views, forms, a form builder, client scripts and change history, with no frontend code to write.
- Client scripts and Web Pages call server methods with `baobab.call_method`.
- A role permissions grid: roles beside every document, grouped by module, with icon toggles, bulk grants per column or module, and saves that never create duplicate rules.
- Sign-in uses an `HttpOnly`, `SameSite=Strict` session cookie, so reloads and new tabs stay signed in. Sessions slide with activity, end after 15 idle minutes and last at most 12 hours.
- The form engine and code editor load only when a record or form opens.
- New `@baobab/ui` package (`sdk/typescript/ui`): Baobab's design tokens, plain CSS components and Tailwind 3 and 4 presets. Desk and the Task app's portal now share one palette and font, and app portals can adopt the same look with one import.
- Clearer Desk for everyday users: a whole list row opens its record (Ctrl or Cmd-click opens a new tab); Build and Operations menus and the development-mode badge appear only to people who can design; forms drop the layout version badge, the "Generated from Baobab metadata." note and a status badge that showed "Draft" for records without one; the Activity toggle and the comment box's Attach button carry text; the comment box says attached files are sent with the comment; the Comments tab shows a count; and a record's activity lists who created it.
- Desk shows documents by their labels ("Background Job", not "BackgroundJob"): form layouts now carry the document's label. Lists have a plain title, a count line and an empty state with a create button; cards drop boilerplate descriptions; forms skip a lone generated "Main" heading and render without a second card around them; the Automation page tells "turned off" apart from "no access" and names the setting; the sign-in pages use the shared tokens and the Baobab logo; Desk's own inputs match form controls.
- Lists filter, sort and count on the server. A filter panel builds conditions per field type (is any of, on or before, has value), sorting is by column header, and filters, search, sort and page live in the address so a filtered list survives going back and can be shared. The document API accepts `filters` as `[field, operator, value]` triples plus `order_by` and `order`, returns the total in `X-Total-Count`, and refuses fields a field policy hides.
- Statuses show as pills coloured by meaning. The module page is a compact list of its documents with record counts, Home links straight to each app's documents, and the Documents page lists every document type grouped by app, with New, Design form and Form script on each row.
- Link fields find their records on the server, so a saved link shows the linked record's name however many records there are, and searching looks past the first page; filters set with `frm.set_filter` now narrow the choices. A record read by id respects record scopes like one read by name.
- Activity avatars show the initials of the person who acted, including on the entry for who created the record; link changes show record names instead of ids, and saves that changed nothing shown are left out. The file manager fills the page.
- Apps can ship records in `baobab/data/`. Seed data (`data/seed/`) reaches every workspace, and an upgrade adds only records with new keys, so edits made in Desk stay. Sample data (`data/sample/`) loads only when asked for: `baobab app install` asks in a clone (`--sample-data/--no-sample-data`), examples chosen in `baobab setup` include it, and `baobab app sample-data <app>` adds it later or on a server. Files can refer to other records and to dates relative to today, and later edits leave history. Each workspace gets a whole set or none of it, through the normal save path; uninstalling removes the records. `baobab app export-data <app>` writes either kind from records in a running Baobab. The Task app ships three projects with tasks, sub-tasks, comments, timesheets and history.
- Apps can ship a document's starting form script as `baobab/client-scripts/<Document>.js`; it is added where the document has none, an upgrade updates a copy nobody edited, and a copy edited in Desk is kept. Scripts' `baobab.get_list` takes list filters and a sort, and `baobab.get_count` counts matching records. The Task app's Project form uses both to show its tasks at a glance: progress, a count per status that opens the matching tasks, and what is blocked or overdue.
- Activity shows field labels instead of field names, and date-only fields show as dates in lists. A new document type keeps the capitals inside words of its name.
- In a clone, `baobab app install` builds the app's Angular portals before its Java module, so the server never meets an unbuilt portal.
- A module's page lists its web pages and portals under **Pages**, so people find them without knowing their addresses, and says **New document** in words where builders add a document type (also on the Documents page).
- A private web page opens after a reload or from a shared link while you are signed in; it used to say you had no access.
- The Task app's web page is now a small task summary in Desk's own style: counts by status that open the matching tasks, and what is due next. Its portal is a quick look rather than a second Desk: 8 tasks and 6 projects at most, with **See all in Desk** for the rest, a short **Build your own** page with the three portal commands, and dialogs that open in the middle of the screen. The seeded developer account is named Developer User.

### Security and access

- Saving a web page takes design rights on Web Page instead of a fixed role name. Developers and System Managers have them; grant **Design** on Web Page to another role that publishes pages.
- Private files are readable only by people who may read the record they are attached to, or by their uploader while unattached, and uploading needs create or edit rights on the document type. Any signed-in user could previously fetch any private file of their tenant by id.
- Realtime is authorized: anonymous and cross-site sockets are refused, connections subscribe only to their own user and tenant, clients cannot publish, and document events reach only users who may read that document type. Desk receives notifications again for users signed in with the session cookie.
- Roles and permissions per module and document: read, create, write, delete and design. Changes apply to open sessions on their next request, and to every server sharing the database within `baobab.security.permission-sync-seconds` (default 2).
- Extension points an app implements as Spring beans:
  - `BaobabAuthenticationProvider` to sign in against any identity store, with `BaobabSignInChallenge` for a second step such as a one-time code.
  - `BaobabTokenAuthenticator` to accept bearer tokens issued by another system.
  - `BaobabCredentialManager` to set and change passwords; local accounts provide one, with endpoints for users and administrators.
  - `BaobabRecordScope` to limit which records a user reaches, such as one branch.
  - `BaobabFieldPolicy` to hide, mask or protect fields on the server.
- Machine clients with hashed secrets for integrations.
- Safe defaults: the H2 console, development actor headers and demo credentials are off unless the `local` profile is active.

### Agent skills

- Skills in `.agents/skills/` teach a coding agent how to build with Baobab, covering apps, documents, business logic, data access, security, forms, portals, background work, integrations, operations, the CLI and testing. The documentation site serves them, and every docs page, to agents over MCP at `https://docs.page/DonnC/baobab/mcp`. See [agent skills](docs/reference/agent-skills.mdx).

### Command line and operations

- **`baobab document apply`** checks and saves a form layout file like the form builder does, and says which fields it adds, removes or changes. `--check` saves nothing, and `baobab document export` gets the current layout. [Documents](docs/build/documents.mdx#apply-a-layout-from-the-command-line)
- Saving a form layout refuses two fields with the same name, names that cannot be columns, and unknown field types, with the field named in the message.
- `python baobab.py` works with Python builds from uv and pyenv, and a failed first run no longer leaves a broken environment behind. Clones work on Node 22, 24, 26 and newer even-numbered releases. `./mvnw` and the installer scripts are executable on macOS and Linux.

- Several separate sites on one server. `sudo baobab site add NAME --port PORT` adds a site with its own OS account, service, runtime, CLI, database and port, refusing a name, port or database another site uses, and `baobab site list` shows every site and whether it is answering.
- Starting a server with many apps stays fast. Baobab records each schema and app changelog it applied and skips unchanged ones, so an unchanged boot no longer pays for every document: schema sync for 300 documents went from 77 s to under 0.1 s in a measured run. `baobab.schema.skip-unchanged=false` runs everything on each start.
- Every app shares one classloader, so `release app` and `app install` refuse an app whose bundled libraries clash with the framework's or another app's versions; `app install` does so before the server is stopped, and upgrades before anything is changed.
- Portal files whose names carry a build hash are cached by browsers for a year; `index.html` is re-checked on every visit.
- Desk filters the module list once there are more than eight modules.
- One `baobab` command: `up`, `down`, `dev`, `setup` and `test` in a clone; `start`, `stop` and `restart` on a packaged server; `status`, `logs`, `app` and `backup` in both.
- `baobab dev` rebuilds and restarts only what changed.
- `baobab app install` takes a backup and rehearses the installation on a copy of the database before installing, on H2 and PostgreSQL.
- `baobab app update` replaces an installed app with a newer release in one command on PostgreSQL. New migrations and portal builds travel in the app's ZIP, and the update is rehearsed the same way.
- One file deploys Baobab to a Linux server. `baobab release bundle` writes `dist/baobab-install.sh`, the installer with the whole release inside; `sudo bash baobab-install.sh` checks every file and installs. The release is kept on the server, so afterwards everything is a `baobab` command: `sudo baobab site add` for a further site and `sudo baobab release import` for a newer release, which also updates every site's CLI. Versions are recorded inside the file. Updates are guarded, with backup and recovery. See [Install on Linux](docs/operate/install.mdx) and [Updates and recovery](docs/operate/updates.mdx).
- `sudo bash baobab-install.sh --replace` starts a server over in one command: it lists every Baobab installation on the server, asks you to type `replace`, then removes them with their data, empties the chosen PostgreSQL database and installs fresh. `--check` shows the list without changing anything.
