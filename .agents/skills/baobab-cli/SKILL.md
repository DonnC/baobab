---
name: baobab-cli
description: Exact reference for the baobab command. Use when you need a Baobab command, flag or argument, or want to run something non-interactively.
---

# Baobab CLI

The `baobab` command builds and runs a Baobab clone or project: the framework (clone only), Desk and the apps in `baobab-apps/`, and looks after their data. It is Java (picocli) and acts on the clone or project that contains the current folder; a clone above wins. `baobab help COMMAND` is authoritative for every option.

A project is a folder with `baobab.json` (`{"baobab": "0.3.0"}`), `baobab-apps/`, the Maven wrapper and `.baobab/`, and no framework source. Its command is `bin/baobab` from the runtime download (`docs/operate/runtime.mdx`). In a folder that is neither, `up`, `app create` and `app install` ask to make it a project on the command's version (no terminal: write `baobab.json` yourself). Every command in a project runs the pinned version: another version is downloaded once into `~/.baobab/runtimes/<v>` (`BAOBAB_HOME`), checked against its `.sha256`, and its command is run instead. In a project `up` and `build` build only apps and portals; Desk, the server and the portal packages come from the runtime; apps build with JitPack's `com.github.DonnC.baobab` packages at `v<pin>`; portals link `.baobab/packages/web` and `ui-angular`, copied from the runtime; `--desk-dev` is clone only. After the pin changes, `up` stops the server, backs up, rewrites each app's parent and core version, rebuilds and starts.

In a clone, run it as `baobab-cli/bin/baobab` (Windows: `baobab-cli\bin\baobab.cmd`). The launcher needs JDK 25 (`JAVA_HOME` or `java` on PATH), builds the command on first use and after its sources change, and starts it from Java's ahead-of-time cache. Link it into PATH to type `baobab`: `ln -sf "$PWD/baobab-cli/bin/baobab" ~/.local/bin/baobab`. Tab completion: `source <(baobab generate-completion)`.

Commands ask on a terminal for what is missing and stop without one, naming the option to pass, so pass options when running unattended. A mistyped command gets a suggestion; `--debug` shows the full error. Exit codes: 0 done, 1 failed, 2 wrong usage, 3 `status` when not running or not ready.

## Run

| Command | What it does |
| --- | --- |
| `baobab up [--watch] [--desk-dev] [--timeout SECONDS]` | Build what changed (no tests) and start Baobab. Desk is served by the server at `http://127.0.0.1:8080/desk-ui/login`. `--watch` rebuilds and restarts on code, metadata and Desk changes, ignoring files the server writes itself (form builder saves); Ctrl+C stops watching and leaves Baobab running. `--desk-dev` runs Desk on Angular's dev server at 4200 instead, for working on Desk (clone only) |
| `baobab build [--all] [--layout DIR]` | Build what changed without starting anything; `--all` builds everything; `--layout` also lays out a runnable server (server, Desk, apps, their extra libraries, `config/baobab.properties`, `bin/baobab-server[.cmd]`, relative `runtime/launch.args`) as the runtime download and Docker image do, plus the project tools: `bin/baobab[.cmd]` and `cli/`, the Maven wrapper in `maven/`, and `packages/` (`web`, built `ui-angular`, `angular-cli.version`) |
| `baobab down` | Stop the server and the Desk dev server; data is kept |
| `baobab status` | Each process, whether it is ready, its address and the loaded apps |
| `baobab logs [APP] [-n N] [-f] [-l LEVEL] [--desk]` | The server's log (`.baobab/logs/baobab-server.log`), or only one app's entries: each entry names the app whose request or job wrote it. `-l warn` shows warnings and errors; `-f` keeps following, also across log rollover; stack traces stay with their entry. `--desk` shows the Desk dev server's output |
| `baobab doctor` | Java, the clone or project, the Maven wrapper, Node.js, git and port 8080 |

"What changed" is decided per part: the framework, each loaded app, each app's Angular portal, and Desk. An app is rebuilt when the framework or one of its portals changed. Build output goes to `.baobab/logs/build.out.log`; a failure shows its error lines.

## Apps

| Command | What it does |
| --- | --- |
| `baobab app list` | The apps in `baobab-apps`, whether each is on, its version, author and the apps it needs |
| `baobab app create [NAME]` | A new app as its own git repository: `--description`, `--package` (Java package), `--label`, `--author` and `--email` (default: your git name and email), `--needs APP,...` (apps it builds on, added to the manifest with `>=` their version and to `pom.xml` as `provided`) |
| `baobab app install SOURCE` | From a git URL (`--branch`), a folder, a zip holding one app, or the name of an app already in `baobab-apps`. Refuses an app whose required apps or versions are missing, or whose id is taken. `--sample-data/--no-sample-data` loads its sample records on the next start (asked when it ships some) |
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

## Backups

| Command | What it does |
| --- | --- |
| `baobab backup [-o FILE] [--no-files]` | The database, uploaded files (`.baobab/files`) and site keys (`.baobab/keys`) in one owner-only zip under `.baobab/backups`. H2 needs Baobab stopped; PostgreSQL uses `pg_dump` |
| `baobab restore FILE [--yes]` | With Baobab stopped, replaces the database, files and keys. Everything that can fail is prepared first and the database switches last, so a failed restore changes nothing. Refuses a backup whose Secret values this site could not read |

There are no key commands: the server creates and keeps the site keys, and `BAOBAB_SECRET_KEY` replaces the current key when set.

## Talking to a running Baobab

`app export-data` and the `document` commands take `--url` (default `BAOBAB_URL`, else `http://127.0.0.1:8080`), `--tenant` (default `BAOBAB_TENANT`, else `default`) and `--user` (default `developer@baobab.local`, which the local development server trusts). For any other server set `BAOBAB_TOKEN` to an access token; plain http is allowed only for this machine.

The database for `backup`, `restore` and `app uninstall` comes from `BAOBAB_DATASOURCE_URL`, `BAOBAB_DATASOURCE_USERNAME` and `BAOBAB_DATASOURCE_PASSWORD`, else the server's local settings (H2 in `.baobab/local-db`).

## Not commands

Servers run the Docker image (`docs/operate/docker.mdx`). Main-record imports, bots and notifications are run from Desk and REST. Tests run with Maven (`./mvnw test`) and npm in `desk/`.
