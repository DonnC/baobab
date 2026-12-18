---
name: baobab-cli
description: Exact reference for the baobab command. Use when you need a Baobab command, flag or argument, are unsure whether a command applies to a clone or a server, or want to run something non-interactively.
---

# Baobab CLI

One `baobab` command for clones and servers. It acts on the clone containing the current folder, including app folders. On a server the installer provides it. `baobab <command> --help` is authoritative for any installed version.

First run in a clone: `python baobab.py up`, which installs the `baobab` command. `python baobab.py <command>` always works. `BAOBAB_NO_COMMAND=1` skips installing the command.

Most commands prompt for missing values, so pass flags when running unattended. Stop the stack before rebuilding.

A Java `baobab` command is replacing this one; until it is done, run it as `baobab-cli/bin/baobab` (Java 25). It has `up [--watch] [--desk-dev] [--timeout SECONDS]` (builds only what changed, without tests, including each app's Angular portals listed in `baobab/portals.json`, which are staged into the app before it is packaged; Desk at `http://127.0.0.1:8080/desk-ui/login`, or the Angular dev server on 4200 with `--desk-dev`), `down`, `status` (exit 3 when not running or not ready), `logs [-n LINES] [-f] [--desk]` and `doctor`. Both commands read the same state, so either can stop what the other started.

Its other commands:

| Command | What it does |
|---|---|
| `app list` | The apps in `baobab-apps`, whether each is on, its author and the apps it needs |
| `app create [NAME]` | A new app: `--description`, `--package`, `--label`, `--author` and `--email` (default: your git name and email), `--needs APP,...`. Asks for what is missing on a terminal |
| `app install SOURCE` | From a git URL (`--branch`), a folder, a release zip, or an app already in `baobab-apps`; refuses an app whose required apps or versions are missing. `--sample-data/--no-sample-data` (asked when the app ships some) |
| `app uninstall APP` | Baobab stopped: backs up (`--no-backup` skips), then removes the app's records, tables and files; its source folder stays. `--yes` skips the question |
| `app export-data APP` | Records from a running Baobab into the app's `baobab/data/sample/<app>.json` (or `--kind seed`): `-d DOCUMENT` (repeatable), `--fixed-dates`, `--comments/--no-comments`, `-o FILE`, `--force` |
| `document export TYPE [-o FILE]` | A document's form layout |
| `document import FILE [--check]` | Saves a layout with the form builder's checks (builder mode); `--check` lists fields added, removed and changed without saving |
| `document check [TYPE] [--json]` | Where the database differs from the documents; changes nothing, exits 1 when something needs doing |
| `backup [-o FILE] [--no-files]` | Database, uploaded files and site keys in one zip under `.baobab/backups`. The local H2 database needs Baobab stopped; PostgreSQL uses `pg_dump` |
| `restore FILE [--yes]` | Baobab stopped: replaces the database, files and keys, all or nothing. Reads backups made by either command |

`baobab help COMMAND` shows a command's options, a mistyped command gets a suggestion, `--debug` shows the full error, and `source <(baobab generate-completion)` adds tab completion in bash and zsh. Commands start from Java's ahead-of-time cache, written by the first run after each build.

Commands that talk to a running Baobab take `--url` (default `BAOBAB_URL` or `http://127.0.0.1:8080`), `--tenant` (default `BAOBAB_TENANT` or `default`) and `--user` (default `developer@baobab.local`, trusted by the local development server); set `BAOBAB_TOKEN` for any other server. The database comes from `BAOBAB_DATASOURCE_URL`, `_USERNAME` and `_PASSWORD`, or the server's local settings.

## Clone

| Command | Purpose |
| --- | --- |
| `baobab up` | Prepare and start the backend and Desk on loopback |
| `baobab up --no-setup` | Start the existing build. While running: restarts the backend only if the installed apps changed; builds apps never built |
| `baobab up --skip-tests` | Skip backend tests |
| `baobab up --timeout SECONDS` | Readiness timeout per service |
| `baobab down` | Stop; data is kept |
| `baobab setup` | Dependencies, tests, build; starts nothing. It builds the framework and your installed apps; example apps install with `app install` like any other |
| `baobab dev [--interval SECONDS]` | Start, then rebuild and restart the backend when you save Java or metadata (Desk design saves are live already). Ctrl+C leaves Baobab running |
| `baobab doctor` | Check prerequisites and workspace health |

## Runtime

| Command | Purpose |
| --- | --- |
| `baobab start`, `stop`, `restart` | Control the service |
| `baobab runtime configure` | `--port`, `--manager`, `--service`, `--context-path`, `--service-sudo`, `--target` |

## Both

| Command | Purpose |
| --- | --- |
| `baobab status [--check] [--port N] [--target PATH]` | State; `--check` fails unless ready and verifies Desk, portal and protected routes |
| `baobab logs [--lines N] [--target PATH]` | Recent logs; the journal for systemd services |
| `baobab --version` | CLI version |
| `baobab auth configure-ad [--target PATH]` | Guided private AD setup for clone/runtime; masked lookup secret, optional Desk management, restart to apply; no directory/password test |

## Apps

| Command | Where | Purpose |
| --- | --- | --- |
| `baobab app list [--target PATH]` | Both | Installed apps |
| `baobab app create` | Clone | `--name`, `--description`, `--module-path`, `--notes`, `--label`, `--author`, `--email`, `--depends-on` (repeatable), optional `--rpa java` |
| `baobab app install SOURCE` | Both | A git URL, local folder or release ZIP |
| `baobab app update RELEASE.zip` | Server | A newer release of an installed app, including migrations and portals |
| `baobab app sample-data NAME` | Both | Load the app's sample records once per workspace at the next start; `--yes` |
| `baobab app export-data NAME` | Clone | Write records from a running Baobab to the app's `baobab/data/sample` (default) or `--kind seed`; `-d DOC`, `--backend`, `--username`, password from `BAOBAB_PASSWORD`; `--force` replaces |
| `baobab app uninstall NAME` | Both | Back up, then remove all the app's data; `--force`, `--backup/--no-backup`, `--target` |
| `baobab app enable NAME [--target PATH]` | Both | Reactivate; in a clone, installs an app already in `baobab-apps/` |
| `baobab app delete NAME` | Both | Uninstall and remove the folder (archived into the backup on a server); same options |

`app install` options: `--build/--no-build` (source only), `--sample-data/--no-sample-data` (clone; asked when omitted), `--branch` (git only), `--target`, `--restart/--no-restart`, `--rehearsal/--no-rehearsal` (server; skipping is recorded), and for PostgreSQL `--writers-paused`, `--side-effects-isolated`, `--rehearsal-db-url`, `--rehearsal-db-user`.

`app update` options: `--target`, `--restart/--no-restart`, `--writers-paused`, `--side-effects-isolated`, `--rehearsal-db-url`, `--rehearsal-db-user`. The rehearsal password is prompted.

## Portals

Arguments are `OWNER` (the app) and `NAME` (the portal id). All run in a clone.

| Command | Purpose |
| --- | --- |
| `baobab portal create [--app APP] [--name NAME] [--path /PATH] [--no-install]` | New Angular portal; asks for what is left out |
| `baobab portal register --app APP --name NAME --path /PATH --source FOLDER` | Register an existing workspace |
| `baobab portal configure --app APP --name NAME` | Add the SDK and Tailwind to an Angular portal; keeps source |
| `baobab portal install --app APP --name NAME [--update-lock]` | Install its locked dependencies |
| `baobab portal dev --app APP --name NAME [--port 4300] [--backend URL]` | Hot-reload server |
| `baobab portal build --app APP --name NAME` | Build Angular and stage assets |
| `baobab portal stage --app APP --name NAME --directory FOLDER` | Stage any built SPA |
| `baobab portal test --app APP --name NAME` | Angular unit tests |
| `baobab portal format --app APP --name NAME` | The workspace's format script |
| `baobab portal e2e --app APP --name NAME [--timeout N]` | Runs the portal's own `e2e` npm script in a real browser on an owned H2 server; the script creates the records it needs |
| `baobab portal sdk-test` | Test the shared SDK |

## Releases

| Command | Where | Purpose |
| --- | --- | --- |
| `baobab release bundle` | Clone | `dist/baobab-install.sh`. `--output`, `--build/--no-build`, `--contract` |
| `baobab release app NAME --output PATH` | Clone | App ZIP; `PATH` is a `.zip` file or a folder. `--build/--no-build` |
| `baobab release server --output PATH` | Clone | Framework ZIP; same `PATH`. `--build/--no-build` |
| `baobab release cli --output DIR` | Clone | CLI wheel |
| `baobab release import INSTALLER` | Server, sudo | Keep a newer release; update every site's CLI |
| `baobab release setup PACKAGE --target PATH [--app ZIP]` | Server | Create a runtime, optionally with apps; the installer and the Docker image use this |
| `baobab release verify --target PATH --portal APP/PORTAL [--context-path PATH]` | Both | Test deployed artifacts on a separate database |

## Guarded upgrades

| Command | Required |
| --- | --- |
| `baobab release upgrade identity` | `--target` |
| `baobab release upgrade prepare` | `--target`, `--contract`, `--package` (repeatable), `--snapshot`; `--writers-paused` |
| `baobab release upgrade rehearse` | `--snapshot`, `--scratch-url`, `--scratch-user`; `--side-effects-isolated` |
| `baobab release upgrade apply` | `--target`, `--snapshot`; `--writers-paused` |
| `baobab release upgrade accept` | `--target`, `--snapshot`; `--writers-paused` |
| `baobab release upgrade restore` | `--snapshot`, `--target`, `--recovery-url`, `--recovery-user` |

## Sites

| Command | Purpose |
| --- | --- |
| `sudo baobab site add NAME --port PORT [--context-path PATH]` | A separate site. NAME is 2 to 31 lowercase letters, digits or hyphens |
| `baobab site list` | Each site, its port, service and whether it answers |

Each site has its own command: `baobab-acme status`, `baobab-acme app update ...`.

## Backup

| Command | Purpose |
| --- | --- |
| `baobab backup create` | `--output`, `--no-files` (uploaded files are included by default), `--target`, `--db-url`, `--db-username`, `--db-password` |
| `baobab backup restore INPUT` | `--safety-backup/--no-safety-backup`, `--target`, `--recovery-db-url`, `--recovery-db-user`, `--db-url`, `--db-username`, `--db-password` |
| `baobab backup verify INPUT` | Check an archive or snapshot, including its site keys, without restoring |

In a clone, `create` archives the database and uploaded files; `restore` replaces both (stop Baobab first; it backs up the current data before replacing it). An uninstalled app's restored data comes back when you install the app again. On a runtime it makes a matched snapshot; stop the runtime first. Backups carry the site key folder (`.baobab/keys`) and restore puts it back; there are no key commands, the server creates and keeps the keys.

## Automation

Independent automation projects use `baobab rpa create --name NAME --directory PATH --language java|python [--package PACKAGE]` rather than `app create`. Register a workflow with `baobab rpa register DESCRIPTOR --principal USER --runtime python|java|external`, using an operator token in `BAOBAB_TOKEN`.

| Command | Purpose |
| --- | --- |
| `baobab rpa start DESCRIPTOR\|NAME[@VERSION] --key KEY [--inputs JSON] [--reference Type/name] [--parent RUN_ID]` | Start a run; the same key returns the same run, different input for it is refused. `--reference` needs edit access to that document |
| `baobab rpa list [--reference Type/name] [--parent RUN_ID] [--state STATE] [--bot NAME]` | Runs newest first |
| `baobab rpa bots [--search TEXT] [--document TYPE]` | Find bots, native or external, across every app |
| `baobab rpa reconcile RUN_ID --evidence TEXT --no-effect\|--effect CODE [--output JSON]` | Settle a run whose effect was uncertain |
| `baobab rpa status RUN_ID` | State, step, `revision`, data and outputs |
| `baobab rpa control RUN_ID pause\|resume\|stop` | Takes effect at the bot's next safe point |
| `baobab rpa data RUN_ID --revision N --data JSON` | Replace a paused, waiting or blocked run's data; refused (409) if the run changed since revision `N` |

Each accepts `--url`, `--tenant`, `--token-env`; tokens are never written into project files. A refused request exits 1 with the server's message. Native example: `java-rpa-playwright`; standalone example: `python-rpa-selenium`.

## Tests

| Command | Purpose |
| --- | --- |
| `baobab test run [--portals]` | Java and CLI regressions on isolated H2 |
| `baobab test cli` | CLI regressions only |
| `baobab test automation [--build/--no-build] [--database h2\|postgres] [--desk] [--live] [--gui]` | Isolated server with automation on, driven through `baobab rpa` commands and Python SDK workers; `--desk` signs in to the built Desk in a browser, `--live` runs bots against public practice sites, `--gui` runs a bot that needs a screen in a visible browser |
| `baobab test load` | `--users`, `--spawn-rate`, `--duration`, `--scenario`, `--label`, `--database`, `--build/--no-build`, `--timeout` |
| `baobab test benchmark` | `--paths`, `--levels`, `--duration`, `--spawn-rate`, `--batch-size`, `--repetitions`, `--label`, `--database`, `--build/--no-build`, `--timeout` |
| `baobab test report` | Regenerate reports |
| `baobab test upgrade --baseline A --candidate B [--app-package C]` | Full upgrade cycle on owned Docker PostgreSQL |

## Environment

| Variable | Purpose |
| --- | --- |
| `BAOBAB_NO_COMMAND` | Skip installing the command |
| `BAOBAB_UPGRADE_SCRATCH_PASSWORD` | Rehearsal password |
| `BAOBAB_UPGRADE_RECOVERY_PASSWORD` | Recovery password |

Avoid passing passwords as arguments, since they end up in shell history and process lists.

## Form layouts

`baobab document export TYPE [--output FILE]` gets a layout; `baobab document apply FILE [--check]` validates and saves it like the form builder (builder mode, `BAOBAB_TOKEN` with design rights). Run `--check` first: it lists fields added, removed and changed.

`baobab document drift [TYPE] [--json]` compares the database with the definitions, changes nothing, and exits 1 when something needs doing.

## Main-record imports

`baobab import --help`: template, upload, check, start, status, rows, list, cancel, resume and errors.
They call `/api/imports` with `--url`, `--tenant`, and `--token-env BAOBAB_TOKEN`. Never pass a token value
on the command line. Mapping for check is a JSON file supplied with `--mapping`; each header maps to a
field or an empty string to ignore. Update templates use `_target` for the record name or ID.
`--clear FIELD` explicitly clears that mapped field for blank update cells; the default preserves values.
`baobab test import [--database h2|postgres]` runs background acceptance checks on a fresh DB.
`baobab test import --review` starts a test-documents-only scratch Desk on 4200 for human verification;
normal installed apps/data are unchanged, and `baobab down` stops it. Its H2 data is disposable.
`baobab test import --desk` checks that running review through the login page and saves screenshots.
`baobab test import --database postgres --performance` measures five submitters with 500 Task inserts each;
this is a local workload measurement, not a demonstrated production capacity.
