# baobab-cli

`baobab` is the command-line tool for a Baobab clone: it builds and runs the framework, Desk and your apps, and looks after their data. It is written in Java with [picocli](https://picocli.info) and needs only the JDK 25 that Baobab itself needs; Node.js is needed to build Desk and portals.

## Use it

From the clone:

```bash
baobab-cli/bin/baobab up        # Windows: baobab-cli\bin\baobab.cmd up
```

The launcher builds the command the first time and again after its sources change. To type `baobab` from anywhere inside the clone, link it into a folder on your PATH:

```bash
ln -sf "$PWD/baobab-cli/bin/baobab" ~/.local/bin/baobab
```

Tab completion for bash and zsh: `source <(baobab generate-completion)`.

## Commands

| Command | What it does |
| --- | --- |
| `baobab up [--watch] [--desk-dev]` | Build what changed and start Baobab with Desk at http://127.0.0.1:8080/desk-ui/login. `--watch` rebuilds and restarts on changes; `--desk-dev` runs Desk on Angular's dev server (port 4200) for working on Desk itself |
| `baobab build [--all]` | Build what changed, without starting anything |
| `baobab down` | Stop Baobab. Data, files and apps are kept |
| `baobab status` | Whether Baobab is running and ready, and where to open it |
| `baobab logs [APP] [-n N] [-f] [-l LEVEL]` | The server's log, or one app's part of it; `-f` keeps following |
| `baobab doctor` | What this machine and clone need |
| `baobab app list` | The apps in `baobab-apps` and whether each is on |
| `baobab app create [NAME]` | A new app, with its author |
| `baobab app install SOURCE` | An app from a git URL, a folder or a zip |
| `baobab app uninstall APP` | Remove an app and all its data (Baobab stopped; backed up first) |
| `baobab app export-data APP` | Records from a running Baobab into the app, as sample or seed data |
| `baobab portal create APP NAME` | An Angular portal in an app |
| `baobab portal dev APP NAME` | Run a portal with live reload against the running Baobab |
| `baobab document export TYPE` | A document's form layout |
| `baobab document import FILE` | Save a form layout with the form builder's checks |
| `baobab document check [TYPE]` | Where the database differs from the documents |
| `baobab backup` | The database, uploaded files and site keys in one zip |
| `baobab restore FILE` | Put a backup back, all or nothing (Baobab stopped) |

`baobab help COMMAND` shows every option; `--debug` shows the full error when a command fails.

## Develop it

The command is the `baobab-cli` Maven module: commands in `com.baobab.cli`, terminal and process helpers in `com.baobab.cli.support`. It depends on `baobab-core` and reuses its rules, such as app dependencies, app data removal and site keys, rather than repeating them. Run its tests with `./mvnw -pl baobab-cli -am test`.
