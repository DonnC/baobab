# Task Operations: an Angular portal shipped with an app

A separate Angular and Tailwind application that the Task app ships and Baobab's server hosts at `/task-portal/`. It reads and writes the same Task records as Desk, under the same accounts and permissions. Deploying it needs no extra Node or Angular process.

## Run it

From the Baobab repository root:

```bash
baobab up
```

Setup installs the Task example if you choose it, with its sample records, builds the portal before the Java module, and starts everything. Open `http://127.0.0.1:8080/task-portal/` and sign in with `developer@baobab.local` / `developer-secret` in tenant `default`. That account exists only in a local workspace.

To add Task's sample records to a workspace that does not have them yet:

```bash
baobab app sample-data task
baobab up --no-setup
```

## What to try

The portal is a quick look, not a second Desk: it shows a few records and links to Desk for the rest.

- **Overview**: totals for all of the workspace's tasks, the next unfinished work and recent projects.
- **Tasks**: the first 8 matching tasks, with search and status and project filters; **See all in Desk** opens the same filter in Desk.
- **Projects**: the 6 most recent, each opening its tasks.
- **Task details**: change status, priority and the handover note, or create a task and find it in Desk.
- **Build your own**: the three commands that create, develop and build a portal like this one.

## How it works

| Operation | Path | Behaviour |
| --- | --- | --- |
| Totals and search | `/api/task/portal/*` | A read-only query owned by the Task app. It needs read permission on Task and Project, and counts and lists only the records the user may read, without the fields hidden from them. |
| Create and update | `/api/document/Task` | The framework's document API: permissions, validation, hooks and history, exactly as in Desk. |
| Sign-in | `/api/auth/*` | The shared `@baobab/portal-sdk`. The token stays in memory, so a reload asks you to sign in again. |
| Permission hints | `/api/system/status` | Hides create and edit actions from read-only accounts. The server still enforces every rule. |
| Hosting | `/task-portal/` | Compiled assets are public; the APIs behind them are not. |

The portal has its own `package.json` and lockfile, independent of Desk, and uses the SDK from `sdk/typescript/portal`. Source is in `src/`. The read model and its controller live in the Task app's Java module, and `src/main/resources/baobab/portals.json` registers the prefix.

## Develop, test and ship

```bash
baobab portal install task operations   # npm ci with the portal's own lockfile
baobab portal dev task operations       # live reload on port 4300, API proxied to 8080
baobab portal test task operations      # unit tests in a headless browser
baobab portal e2e task operations       # a real browser against a fresh in-memory server
baobab portal build task operations     # production build, staged for the app
baobab release app task --output task-release.zip
```

`npm run test:summary` checks the summary web page the app ships.

`portal e2e` runs `tests/portal.e2e.mjs`, which creates its own records, against its own server with an empty in-memory database and never touches your workspace. Its logs, screenshots and results are kept in `.baobab/test-runs/<run-id>/`. On Linux, install headless Chromium and set `CHROME_BIN`.
