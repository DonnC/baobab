---
name: baobab-apps
description: Create and structure Baobab apps. Use when creating a new app, understanding baobab-app.json, working with an app's git repository, making one app depend on another, adding a Java library to an app, or building a release ZIP.
---

# Baobab apps

An app packages documents, Spring components and optional portals. Custom apps use their own repositories inside `baobab-apps/`. Task, Organization and Java Playwright are optional reference apps (Organization: units in a tree, assignments, superiors for workflows, records by unit, `OrganizationDirectory` and `/api/organization`); source presence does not imply installation. Apps run with the framework's privileges. `baobab-apps/python-rpa-selenium` is a normal standalone Python project, not an installed Java app; its worker lifecycle is independent of Desk.

## Create an app

Pass every value so nothing prompts:

```bash
baobab app create Expenses --description "Employee expense requests" \
  --package com.example.expenses --label Expenses \
  --author "Ada Lovelace" --email ada@example.com
```

This creates `baobab-apps/baobab-expenses`, registers it and runs `git init`. The author and email default to git's `user.name` and `user.email`; both are required, and Installed App shows them.

Bots are ordinary app code (copy the workflow configuration and step from the `java-rpa-playwright` example) or standalone Java or Python projects on the SDKs (`python-rpa-selenium`, whose `tools/register.py` enrolls a worker through `POST /api/automation/external/workflows`). Enable the experimental engine explicitly. SDK artifacts are local preview builds, not promised public packages.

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
baobab up
```

While changing code, run `baobab up --watch`: it rebuilds and restarts the server when you save Java or metadata. Saves from Desk's form builder are live already and do not restart it.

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

Important: Baobab scans Spring components **only under `package_name`**. A `@Component`, `@Service`, `@RestController` or `@Bean` outside that package never loads, with no error. `app_id` is also the document `module`, and the name you pass to `baobab portal`, `baobab logs` and `baobab app uninstall`.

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

After that, use plain `git pull` and `git push` inside the app folder. Servers never clone; the app is built into the Docker image (`baobab-operations`).

Do not commit an app into the framework repository, and run git commands for an app from the app's own folder.

## Build without a clone

The framework's Java packages are on JitPack from each release tag (group `com.github.DonnC.baobab`, version = the tag): `baobab-parent`, `baobab-core`, `baobab-rpa-sdk`, and the test kit `baobab-test` (with `baobab-ai` and `baobab-server`'s `lib` jar, which it needs). An app outside a clone sets `<parent>` to `com.github.DonnC.baobab:baobab-parent:TAG` with an empty `<relativePath/>`, adds the `https://jitpack.io` repository, its own `groupId` and `version`, and depends on `com.github.DonnC.baobab:baobab-core:TAG` as `provided`. `jitpack.yml` builds only those; a framework module JitPack should publish must state its own group and version. docs/build/documents.mdx has the full POM. In a project (`baobab-cli` skill), `baobab app create` writes this POM for the pinned version, and `up` moves it when `baobab.json` changes.

## Depend on another app

Shared capabilities such as customer lookup, messaging or directory sign-in belong in their own app. Others inject its Spring services rather than reimplementing them.

```bash
baobab app create Payouts --needs customer
```

This adds the dependency to `baobab-app.json` and a `provided` Maven dependency to `pom.xml`. For an existing app, add both by hand:

```json
"dependencies": ["baobab-core", "customer >=0.2.0,<1.0.0"]
```

A dependency is an app id or artifact id, optionally followed by comma-separated constraints.

| Operation | Check |
| --- | --- |
| Build | Dependency modules build first |
| `app install` | Refused until each dependency is installed and in range |
| `app uninstall` | Refused while an installed app depends on it |
| `app disable` / `Baobab.apps().disable` | Refused while an app that is on depends on it; `enable` until its dependencies are on |
| Server start | Refused if an installed app's dependency is missing or out of range; update related apps together |

Treat a shared app's services as a public API. Keep breaking changes behind a new major version.

An app can also react to another app's documents with no compile dependency: take `BaobabDocument` in a hook and read fields by name. See `baobab-business-logic`.

## Extend another app, catalogs, versions

Extend without editing it: custom fields your app owns; hooks on its document types by name; `resource = "*"` (ASYNC,
AFTER_SAVE/AFTER_DELETE) for every type; extension points: the offering app publishes a Java interface and injects
`List<TheInterface>` (ordered by `@Order`), dependent apps implement it as beans. Turned-off apps' extension beans stay
loaded, so callers check `Baobab.apps()`. Install by name: `baobab app install NAME[@VERSION]`, catalog JSON
`{"apps":[{"name","label","description","author","versions":[{"version","git","tag","path"} | {"version","zip","sha256"},"baobab"]}]}`;
list with `baobab app list --catalog`. Versions: major.minor.patch, the same in manifest and pom; major for breaking a
service, extension point, field or REST response. Publish: tag `vX.Y.Z`, attach the `app build` zip, add to a catalog.
See `docs/build/documents.mdx`.

## Libraries

Add any Java library to the app's `pom.xml` as usual. The app's build copies runtime dependencies into `target/runtime-lib/`, leaving out JARs the framework provides and JARs of apps you depend on; `baobab up` and the Docker image load them in Boot's launch classloader before auto-configuration runs. Do not work around a missing app dependency by adding it to the framework POM.

**All apps share one classloader, so only one version of each library can load**, and the framework's own version always wins. `baobab up` refuses to start an app that brings a different version of a framework library or of another app's library. To resolve a conflict, align the versions, or move the library into a shared app that others depend on.

Check `pom.xml` in the repository root for the framework's managed versions. Avoid libraries that bring their own Spring or Jackson. Baobab uses Jackson 3: import `tools.jackson.databind` (annotations stay in `com.fasterxml.jackson.annotation`), and prefer `BaobabJsonUtils` for common JSON work.

## Turn an app off

`baobab app disable expenses` (or Desk's **Turn off** on the Installed App form, or `Baobab.apps().disable("expenses")`)
keeps every record and file and needs no restart: at once on every server through the `baobab.app-switched` site event (within 30 seconds for
the CLI's file change, or a server that missed the message) its screens, document types, REST, portals, reports, jobs, schedules, hooks, listeners and assistant tools
are closed to everyone. Its code stays loaded; `com.baobab.core.module.AppsTurnedOff` is what the framework checks.
`enable` brings it back as it was; scheduled jobs resume at their next time without catching up. Main
workspace System Managers only; each change is an Installed App Event with who made it. See `docs/operate/apps.mdx`.

## Remove an app locally

```bash
baobab down
baobab app uninstall expenses      # Back up, then remove all its data; the source stays
baobab app install expenses        # Bring it back, with empty data
```

Uninstall removes everything the app left: its tables, its rows in shared tables (comments, files, versions, permissions, pages, number sequences, bot runs about its documents), its custom fields, its migration history and stored files, so installing it again starts clean. It asks first (`--yes` in scripts) and backs up first (`--no-backup` skips it, and then nothing can be undone). It is refused while an installed app depends on it.

## Scale

Apps share a JVM, database connections and host resources. Many apps are fine at startup, because unchanged schema work is skipped, but they do not scale or fail independently. Budget connections, startup work and background activity together.

## App Home

`baobab/home.page.json` is the page an app opens on in Desk: `{ "name", "title", "blocks": [...], "client_script", "web_page" }`. `web_page` (a web page route) shows that page in place of the blocks, inside Desk; the blocks come back when it is cleared. Blocks: `Shortcut`, `Number`, `List`, `Links`, `Text`, `Spacer`, `Html`, `Apps`, `MostUsed` (the person's own most-opened types; that app's only on an app home; `settings.limit` 4/8/12; no extra request). Arrange it in Desk with **Customize** and save it **In the app's files**, or write it. Full settings: docs/build/app-home.mdx.

```json
{ "fieldname": "late", "type": "Number", "label": "Overdue", "width": "quarter",
  "settings": { "document": "Task", "tone": "danger", "filters": [{ "field": "due_date", "op": "<", "value": "@today" }] } }
```

- `Shortcut`: `document` opens its list (with `filters`), `"open": "new"` a new record, `"open": "page"` with `page` a web page route or `app/portal`, `"open": "address"` the `target`. `"count": "{} open"` shows how many.
- Numbers and lists read only what the person may see and refresh when records change. After your own SQL call `Baobab.realtime().changed("Task")`.
- Other values come from a script: `frm.set_value('rate', ...)`, with `frm.cache` for slow answers. Put rules in Java endpoints.
- `Baobab.homes()` and `/api/system/apps/{app}/home` do the same for code. Desk's own first page has the id `desk`.
