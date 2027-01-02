---
name: baobab-cli
description: Exact reference for the baobab command. Use when you need a Baobab command, flag or argument, or want to run something non-interactively.
---

# Baobab CLI

The `baobab` command builds and runs a Baobab clone or project: the framework (clone only), Desk and the apps in `baobab-apps/`, and looks after their data; in a server folder it installs built apps and upgrades. It is Java (picocli) and acts on the clone, project or server folder that contains the current folder; a clone above wins, then a project. `baobab help COMMAND` is authoritative for every option.

A project is a folder with `baobab.json` (`{"baobab": "0.3.0"}`), `baobab-apps/`, the Maven wrapper and `.baobab/`, and no framework source. Its command is `bin/baobab` from the runtime download (`docs/operate/runtime.mdx`). In a folder that is neither, `up`, `app create` and `app install` ask to make it a project on the command's version (no terminal: write `baobab.json` yourself). Every command in a project runs the pinned version: another version is downloaded once into `~/.baobab/runtimes/<v>` (`BAOBAB_HOME`), checked against its `.sha256`, and its command is run instead. In a project `up` and `build` build only apps and portals; Desk, the server and the portal packages come from the runtime; apps build with JitPack's `com.github.DonnC.baobab` packages at `v<pin>`; portals link `.baobab/packages/web` and `ui-angular`, copied from the runtime; `--desk-dev` is clone only. After the pin changes, `up` stops the server, backs up, rewrites each app's parent and core version, rebuilds and starts.

In a clone, run it as `baobab-cli/bin/baobab` (Windows: `baobab-cli\bin\baobab.cmd`). The launcher needs JDK 25 (`JAVA_HOME` or `java` on PATH), builds the command on first use and after its sources change, and starts it from Java's ahead-of-time cache. Link it into PATH to type `baobab`: `ln -sf "$PWD/baobab-cli/bin/baobab" ~/.local/bin/baobab`. Tab completion: `source <(baobab generate-completion)`.

Commands ask on a terminal for what is missing and stop without one, naming the option to pass, so pass options when running unattended. A mistyped command gets a suggestion; `--debug` shows the full error. Exit codes: 0 done, 1 failed, 2 wrong usage, 3 `status` when not running or not ready.

## Run

| Command | What it does |
| --- | --- |
| `baobab up [--watch] [--desk-dev] [--timeout SECONDS]` | Build what changed, plus the apps that depend on a changed app (no tests) and start Baobab. Desk is served by the server at `http://127.0.0.1:8080/desk-ui/login`. `--watch` rebuilds and restarts on code, metadata and Desk changes, ignoring files the server writes itself (form builder saves); Ctrl+C stops watching and leaves Baobab running. `--desk-dev` runs Desk on Angular's dev server at 4200 instead, for working on Desk (clone only). Hands `.baobab/local.properties` (this computer's settings, git-ignored, warn unless 600) to the server via `spring.config.additional-location`; env vars win. Uses Redis at `baobab.redis.url` / `BAOBAB_REDIS_URL` (default `127.0.0.1:6379`) when it answers a PING (or the URL carries a password); otherwise, including a Redis that wants a password, starts the server with Redis off (memory, one server) and says so |
| `baobab build [--all] [--layout DIR]` | Build what changed without starting anything; `--all` builds everything; `--layout` also lays out a runnable server (server, Desk, apps, their extra libraries, `config/baobab.properties`, `bin/baobab-server[.cmd]`, relative `runtime/launch.args`) as the runtime download and Docker image do, plus the project tools: `bin/baobab[.cmd]` and `cli/`, the Maven wrapper in `maven/`, and `packages/` (`web`, built `ui-angular`, `angular-cli.version`) |
| `baobab down` | Stop the server and the Desk dev server (and its helper processes); data is kept. The server gets `baobab.local.stop-file` (`.baobab/state/engine.stop`): on Windows `down` creates it for a clean stop and ends the process only after 20 s. On Windows the CLI also passes `baobab.local.ignore-interrupt` and loads a Node shim so Ctrl+C in the terminal leaves both running; closing the terminal stops them (`LocalProcessControl`). `docs/reference/cli.mdx` On Windows |
| `baobab status` | Each process, whether it is ready, its address and the loaded apps |
| `baobab logs [APP] [-n N] [-f] [-l LEVEL] [--desk]` | The server's log (`.baobab/logs/baobab-server.log`), or only one app's entries: each entry names the app whose request or job wrote it. `-l warn` shows warnings and errors; `-f` keeps following, also across log rollover; stack traces stay with their entry. `--desk` shows the Desk dev server's output |
| `baobab doctor` | Java, the clone or project, the Maven wrapper, Node.js, git and port 8080 |

"What changed" is decided per part: the framework, each loaded app, each app's Angular portal, and Desk. An app is rebuilt when the framework or one of its portals changed. Build output goes to `.baobab/logs/build.out.log`; a failure shows its error lines.

## Apps

| Command | What it does |
| --- | --- |
| `baobab app list` | The apps in `baobab-apps`, whether each is on, its version, author and the apps it needs. `--catalog [URL_OR_FILE]` lists the apps installable by name instead |
| `baobab app build APP` | Build what changed, then write `APP/target/<artifact>-<version>.zip`: one folder named after the app with its built resources (metadata, changelogs, built portals) and `lib/` (its jar and the libraries it brings beyond the framework's). The package's `baobab-app.json` gets `baobab_version`, the Baobab version it was built with: informational, never a limit. Clone or project only; the app must be installed there |
| `baobab app create [NAME]` | A new app as its own git repository: `--description`, `--package` (Java package), `--label`, `--author` and `--email` (default: your git name and email), `--needs APP,...` (apps it builds on, added to the manifest with `>=` their version and to `pom.xml` as `provided`) |
| `baobab app install SOURCE` | From a git URL (`--branch`), a folder, a zip holding one app, the name of an app already in `baobab-apps`, or a catalog name (`task`, `task@0.1.0`) from `--catalog URL_OR_FILE`, else `BAOBAB_APP_CATALOG`, else Baobab's `catalog/apps.json` (git+tag+path, or zip with a required SHA-256, 500 MB max). Refuses an app whose required apps or versions are missing, or whose id is taken. `--sample-data/--no-sample-data` loads its sample records on the next start (asked when it ships some) |
| `baobab app disable APP` / `baobab app enable APP` | Turns an installed app off or on again without removing anything; no restart: a running Baobab applies it within 30 seconds (Desk, Java and REST apply it at once on every server, via the `baobab.app-switched` site event). Refused while an app that is on needs it, or until the apps it needs are on. Desk's Installed App form has Turn off / Turn on for System Managers (after confirming it is them); Java `Baobab.apps()`, REST `POST /api/system/apps/{app}/disable|enable` (needs a recent confirmation, `BB-17` otherwise) |
| `baobab app uninstall APP` | With Baobab stopped and no app depending on it: backs up (`--no-backup` skips), then removes the app's records, tables, custom fields and files in one transaction. Its source folder stays. `--yes` skips the question |
| `baobab app export-data APP` | Records from a running Baobab into `src/main/resources/baobab/data/sample/<app>.json`, or `--kind seed`. Links between exported records become `$ref`, dates become relative to today unless `--fixed-dates`; `-d DOCUMENT` (repeatable), `--comments/--no-comments`, `-o FILE`, `--force` |

New apps load with `baobab up`.

## Portals

| Command | What it does |
| --- | --- |
| `baobab portal create APP NAME [--prefix /PATH]` | An Angular workspace in `APP/portals/NAME`, made with the Angular CLI version Desk uses, linked to the framework's `@baobab/web` and `@baobab/ui-angular`, with Tailwind, and listed in the app's `baobab/portals.json`. The address (default `/NAME`) must not be Baobab's own or overlap another portal or web page |
| `baobab portal dev APP NAME [--port 4300] [--url URL]` | Angular's dev server with live reload, sending `/api` and `/files` to the running Baobab. Ctrl+C stops it |

`baobab up` and `baobab build` build every Angular portal of the loaded apps and stage it into `src/main/resources/baobab/portals/NAME`, refusing source maps, hidden files, keys, links and a build for the wrong address.

## Form layouts and the database

| Command | What it does |
| --- | --- |
| `baobab document export TYPE [-o FILE]` | A document's form layout; printed when `-o` is left out |
| `baobab document import FILE [--check]` | Saves a layout with the form builder's checks (the server must run in builder mode). `--check` lists fields added, removed and changed and saves nothing. A new document needs its app (`module`) installed |
| `baobab document check [TYPE] [--json]` | Where the database differs from the document definitions; changes nothing, exits 1 when something needs doing |

## Bots

These use the same REST as Desk.

| Command | What it does |
| --- | --- |
| `baobab bot list [--search TEXT]` | The bots, their state, app, the documents they work on and what they use |
| `baobab bot start BOT [--key KEY] [--input JSON\|@FILE] [--record TYPE/NAME]` | Starts a run. While a run with the same `--key` is unfinished, that run comes back |
| `baobab bot runs [--bot BOT] [--state STATE] [--limit N]` | Runs, newest first |
| `baobab bot run RUN` | One run: state, why, what it waits for, and its steps |
| `baobab bot control RUN COMMAND [--signal NAME] [--data JSON\|@FILE]` | pause, resume, stop, try-again, or signal |

## Backups

| Command | What it does |
| --- | --- |
| `baobab backup [-o DIR] [--no-files] [--full] [--encrypt]` | One `baobab-<time>.tar.zst` (zstd tar, owner-only, default `.baobab/backups`) with a `baobab-<time>.json` manifest beside it; written as `.partial`, renamed when complete; refuses without disk room. The database is whole in every backup: PostgreSQL by `pg_dump` directory format in up to 8 parallel jobs while running, tools from PATH if their version is at least the server's, else the `postgres:<major>-alpine` image in Docker; H2 as gzipped SQL. Uploaded files are listed in full but held only when new or changed since the previous backup in that folder; every file again after `baobab.backup.full-every-days` (7) or with `--full`. The manifest's `needs` lists the backups it reads files from. `--encrypt` (or `BAOBAB_BACKUP_PASSPHRASE`) encrypts every entry but the manifest, names included. |
| `baobab restore FILE [--yes]` | With Baobab stopped, replaces the database, files and keys from a `.tar.zst` backup, reading files from the backups it needs (they must be beside it). An encrypted backup asks for its passphrase (or reads `BAOBAB_BACKUP_PASSPHRASE`). Everything that can fail is prepared first and the database switches last, so a failed restore changes nothing. PostgreSQL loads into a new database in parallel and swaps names in one step, keeping the old one as `<db>_before_restore_<time>`; needs CREATEDB and no other connections, else (no CREATEDB) restores in place in one transaction. Refuses a backup whose Secret values this site could not read, and `.zip` or folder backups from earlier versions. |

There are no key commands: the server creates and keeps the site keys, and `BAOBAB_SECRET_KEY` replaces the current key when set. Rotating and retiring keys is done in Desk (**Users → Site key**) or REST (`/api/system/secret-keys`).

## Talking to a running Baobab

`app export-data` and the `document` commands take `--url` (default `BAOBAB_URL`, else `http://127.0.0.1:8080`), `--tenant` (default `BAOBAB_TENANT`, else `default`) and `--user` (default `developer@baobab.local`, which the local development server trusts). For any other server set `BAOBAB_TOKEN` to an access token; plain http is allowed only for this machine.

The database for `backup`, `restore` and `app uninstall` comes from `BAOBAB_DATASOURCE_URL`, `BAOBAB_DATASOURCE_USERNAME` and `BAOBAB_DATASOURCE_PASSWORD`, else the server's local settings (H2 in `.baobab/local-db`).

## Not commands

Servers run the Docker image (`docs/operate/docker.mdx`). Main-record imports, bots and notifications are run from Desk and REST. Tests run with Maven (`./mvnw test`) and npm in `desk/`.

## Server folder

A server folder is a runtime download, or `baobab build --layout DIR` output, that a server runs from: it has `runtime/launch.args` and `baobab-server/server.jar`. Its own `bin/baobab` (Windows `bin\baobab.cmd`) works in it. A service manager or `bin/baobab-server` starts the server; the command never does.

| Command | What it does |
| --- | --- |
| `baobab status` | Whether the server answers on `server.port` from `config/baobab.properties`, the Baobab version and the apps; exit 3 when not ready |
| `baobab logs`, `baobab app list`, `baobab doctor` | As in a clone |
| `baobab app install PACKAGE.zip` | With the server stopped, installs a package from `baobab app build`, replacing an earlier version of the app, records it in `.baobab/installed-apps.json` and rewrites `runtime/launch.args`. The Baobab version the app was built with is shown: newer than the server is a warning, older is a note; neither refuses. App dependencies are still checked. A library clash with the framework or another app is a warning (the framework's or the first app's copy loads); while developing it is refused. A failed install puts the previous version back. `--sample-data` |
| `baobab app uninstall APP` | As in a clone, with the server stopped; rewrites `runtime/launch.args` |
| `baobab backup`, `baobab restore FOLDER` | The database in `config/baobab.properties` (`${BAOBAB_DB_URL}` and the rest from the environment, as the server reads them), `.baobab/files` and `.baobab/keys` |
| `baobab upgrade RUNTIME_ZIP [--yes] [--no-backup]` | With the server stopped: checks the zip against a `.sha256` beside it, refuses an older version, shows each app's built-with version, backs up, unpacks the new runtime beside the folder, copies `baobab-apps/`, `.baobab/installed-apps.json` and `config/baobab.properties` (the new default stays as `baobab.properties.new`), writes its arguments, renames the folder to `<name>-<old version>` and moves the new one into its place, then `.baobab/`. The path stays the same, so the service needs no change. If the rename fails (a file in use on Windows), the new folder is left as `<name>.upgrade` |

`up`, `build`, `down`, `app create`, `app build`, `app export-data` and `portal` refuse in a server folder and say what works there.
