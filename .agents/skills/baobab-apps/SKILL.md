---
name: baobab-apps
description: Create and structure Baobab apps. Use when creating a new app, understanding baobab-app.json, working with an app's git repository, making one app depend on another, adding a Java library to an app, or building a release ZIP.
---

# Baobab apps

An app packages documents, Spring components and optional portals. Custom apps use their own repositories inside `baobab-apps/`. Task and Java Playwright are optional reference apps; source presence does not imply installation. Apps run with the framework's privileges. `baobab-apps/python-rpa-selenium` is a normal standalone Python project, not an installed Java app; its worker lifecycle is independent of Desk.

## Create an app

Stop the stack first, then pass every value so nothing prompts:

```bash
baobab down
baobab app create --name expenses --description "Employee expense requests" \
  --module-path com.example.expenses --label Expenses --notes "" \
  --author "Ada Lovelace" --email ada@example.com
```

This creates `baobab-apps/baobab-expenses`, registers it and runs `git init`. The author and email default to git's `user.name` and `user.email`; both are required, and Installed App shows them.

For native automation, append `--rpa java`: an ordinary app with separate workflow configuration and step. For independent projects use `baobab rpa create --name NAME --directory PATH --language java|python`; these never enter the installed-app registry. Independent Python scaffolds include a pinned SDK under their own `sdk/`; Java depends only on `com.baobab:baobab-rpa-sdk`. Workflow versions derive from one app manifest or external descriptor. Operator-approved `baobab rpa register` enrolls external workers. Optional examples: `java-rpa-playwright` (native app) and `python-rpa-selenium` (standalone source). Enable the experimental engine explicitly. SDK artifacts are local preview builds, not promised public packages.

```text
baobab-expenses/
  pom.xml
  src/main/java/com/example/expenses/
    document/     Generated _X.java and your X.java
    service/      XService.java
  src/main/resources/
    baobab-app.json
    baobab/metadata/       X.bresource.json
    baobab/authoring/      X.document.json
    baobab/roles/          X.role.json, optional: roles the app ships (baobab-security)
    baobab/portals.json    Optional
    baobab/portals/<id>/   Staged portal builds
    baobab/home.page.json  Optional: the app's first page in Desk (see App Home below)
    baobab/web-pages/      X.webpage.json, optional
    baobab/client-scripts/ X.js, optional: a document's form script; unedited copies update on upgrade (baobab-forms)
    baobab/data/seed/      *.json, optional: records every workspace gets; new keys added on upgrade (docs/build/app-data.mdx)
    baobab/data/sample/    *.json, optional: example records, loaded only when asked for
    db/changelog/updates/  Liquibase XML
  src/test/java/com/example/expenses/
  portals/<id>/            Portal source, optional
```

Then build and start:

```bash
baobab setup
baobab up --no-setup
```

While changing code, run `baobab dev`: it rebuilds and restarts the backend when you save Java or metadata. Saves from Desk's form builder are live already and do not restart it.

## The manifest

`src/main/resources/baobab-app.json`:

```json
{
  "app_id": "expenses",
  "app_name": "baobab-expenses",
  "app_label": "Expenses",
  "package_name": "com.example.expenses",
  "artifact_id": "baobab-expenses",
  "version": "0.1.0",
  "manifest_version": "1",
  "dependencies": ["baobab-core"],
  "installed": false,
  "enabled": false,
  "author": "Ada Lovelace",
  "author_email": "ada@example.com",
  "description": "Employee expense requests"
}
```

Important: Baobab scans Spring components **only under `package_name`**. A `@Component`, `@Service`, `@RestController` or `@Bean` outside that package never loads, with no error. `app_id` is also the document `module`, and the name you pass to `baobab portal`, `baobab release app` and `baobab app uninstall`.

Bump `version` for each release; it is what dependency constraints compare.

## Where things go

| Code | Location | Skill |
| --- | --- | --- |
| Fields, naming, relations | `baobab/metadata/`, `baobab/authoring/` | `baobab-documents` |
| Rules for one document | `service/XService.java` | `baobab-business-logic` |
| Cross-cutting reactions | A `@Component` with `@BaobabHook`, or a `BaobabDocumentListener` | `baobab-business-logic` |
| Business endpoints | A `@RestController` | `baobab-data-access` |
| Roles and document actions | `baobab/roles/`, `@BaobabMethod(permission = ...)` | `baobab-security` |
| Identity, scopes, field policies | Spring beans | `baobab-security` |
| Recurring and heavy work | `@BaobabJob` methods | `baobab-background-work` |
| Custom frontends | `portals/<id>/` | `baobab-portals` |

`baobab-apps/baobab-task` has a working example of each; the table in its README says where. Its portal shows routes, a session service, `resource`, Signal Forms and `@baobab/ui-angular`.

## Repositories

```bash
cd baobab-apps/baobab-expenses
git remote add origin https://github.com/team/baobab-expenses.git
git add . && git commit -m "Create Expenses app" && git push -u origin main
```

A teammate with their own clone installs from the URL, which clones into `baobab-apps/`, registers and builds it:

```bash
baobab app install https://github.com/team/baobab-expenses.git
baobab app install git@github.com:team/baobab-expenses.git --branch develop
baobab app install ../baobab-expenses        # Copy a local folder
```

After that, use plain `git pull` and `git push` inside the app folder. `baobab app delete` refuses a folder with uncommitted or unpushed work. Servers never clone; they take release ZIPs.

Do not commit an app into the framework repository, and run git commands for an app from the app's own folder.

## Depend on another app

Shared capabilities such as customer lookup, messaging or directory sign-in belong in their own app. Others inject its Spring services rather than reimplementing them.

```bash
baobab app create --name payouts --depends-on customer
```

This adds the dependency to `baobab-app.json` and a `provided` Maven dependency to `pom.xml`. For an existing app, add both by hand:

```json
"dependencies": ["baobab-core", "customer >=0.2.0,<1.0.0"]
```

A dependency is an app id or artifact id, optionally followed by comma-separated constraints.

| Operation | Check |
| --- | --- |
| Build | Dependency modules build first |
| Release | The dependency's JAR is left out; it ships in its own release |
| Install, enable | Refused until each dependency is installed, enabled and in range |
| Uninstall, delete, deactivate | Refused while an enabled app depends on it |
| Update | The resulting set must satisfy every constraint; update the required app first |
| Server start | Refused if an enabled app's dependency is missing or disabled |

Treat a shared app's services as a public API. Keep breaking changes behind a new major version.

An app can also react to another app's documents with no compile dependency: take `BaobabDocument` in a hook and read fields by name. See `baobab-business-logic`.

## Libraries

Add any Java library to the app's `pom.xml` as usual. `baobab release app` copies runtime dependencies into the release's `lib/`, leaving out JARs the framework provides and JARs of apps you depend on.

Normal CLI source-app builds also collect `target/runtime-lib`. CLI clone and packaged startup place app-only libraries in Boot's launch classloader before optional auto-configuration runs; framework duplicates and version conflicts are excluded/refused. App classes remain registered from installed apps. Do not work around a missing app dependency by adding it to the framework POM or assume raw `java -jar` provides CLI library discovery.

**All apps share one classloader, so only one version of each library can load**, and the framework's own version always wins. `baobab release app` and `baobab app install` refuse an app bundling a different version of a framework library. Installing also refuses a clash with an installed app, before the server stops. To resolve a conflict, align the versions, or move the library into a shared app that others depend on.

Check `pom.xml` in the repository root for the framework's managed versions. Avoid libraries that bring their own Spring or Jackson. Baobab uses Jackson 3: import `tools.jackson.databind` (annotations stay in `com.fasterxml.jackson.annotation`), and prefer `BaobabJsonUtils` for common JSON work.

## Build a release

```bash
baobab down
baobab release app expenses --output dist/expenses-release.zip
```

This tests and compiles the app and its registered portals. The ZIP holds the JAR, metadata, migrations, libraries and portal builds. Use `--no-build` only to package an existing verified build.

Then see `baobab-operations`: `baobab app install` for a server that lacks the app, `baobab app update` for one that has it.

## Remove an app locally

```bash
baobab app uninstall expenses      # Back up, then remove all its data; the source stays
baobab app enable expenses         # Reactivate; its tables are created again, empty
baobab app delete expenses         # Uninstall and remove the folder too
```

Stop the stack before these. Uninstall and delete remove everything the app left: its tables, its rows in shared tables (comments, files, versions, permissions, pages, number sequences, bot runs about its documents), its migration history and stored files, so installing it again starts clean. Both ask first (`--force` in scripts) and back up first (`--no-backup` skips it, and then nothing can be undone). The plan comes from the app's own metadata and changelogs, including tables only its changelogs create; Liquibase history is matched by file name and changeset id, never file name alone.

## Scale

Apps share a JVM, database connections and host resources. Many apps are fine at startup, because unchanged schema work is skipped, but they do not scale or fail independently. Budget connections, startup work and background activity together.

## App Home

`baobab/home.page.json` is the page an app opens on in Desk: `{ "name", "title", "blocks": [...], "client_script" }`. Blocks: `Shortcut`, `Number`, `List`, `Links`, `Text`, `Spacer`, `Html`, `Apps`. Arrange it in Desk with **Customize** and save it **In the app's files**, or write it. Full settings: docs/build/app-home.mdx.

```json
{ "fieldname": "late", "type": "Number", "label": "Overdue", "width": "quarter",
  "settings": { "document": "Task", "tone": "danger", "filters": [{ "field": "due_date", "op": "<", "value": "@today" }] } }
```

- `Shortcut`: `document` opens its list (with `filters`), `"open": "new"` a new record, `"open": "page"` with `page` a web page route or `app/portal`, `"open": "address"` the `target`. `"count": "{} open"` shows how many.
- Numbers and lists read only what the person may see and refresh when records change. After your own SQL call `Baobab.realtime().changed("Task")`.
- Other values come from a script: `frm.set_value('rate', ...)`, with `frm.cache` for slow answers. Put rules in Java endpoints.
- `Baobab.homes()` and `/api/system/apps/{app}/home` do the same for code. Desk's own first page has the id `desk`.
