# Bots Demo

An example app with two bots that work on a sample web page, one written with Playwright and one with Selenium. It
shows the framework's bot API, not a real integration.

| Part | What it is |
|---|---|
| **Supplier Request** | A document to register a supplier, with its generated `SupplierRequest` class and `SupplierRequestService`. Setting its status to **Ready** starts the first bot |
| **Sample Supplier Registry** | A public page at `/bots-demo/registry` standing in for another system: sign in, register, look up. It stores nothing |
| `register-supplier` | Playwright. Signs in, registers the supplier, keeps a screenshot, starts `check-supplier` and waits for its answer, then saves the reference on the request |
| `check-supplier` | Selenium. Looks the supplier up on the registry (three tries) and answers `found`. Started from a request's bot tab, it checks that request |
| `PlaywrightBrowser`, `SeleniumBrowser` | Resources: each opens a browser for a run, using the Bot's **Browser** and **Headless** settings, and closes it when the run ends or waits |
| `SupplierRequestHooks` | Starts `register-supplier` when a request becomes Ready, keyed by the request's name |

## Run it

1. Install the app: `baobab app install bots-demo`, then start Baobab with `baobab up`.
2. Playwright downloads its browser on first use. Selenium needs Chrome installed (or set **Browser** on the
   `check-supplier` Bot to Edge, Firefox or Safari).
3. In Desk, open **Bots** in the sidebar, then each bot, and set **Run as** to a user that may read and write Supplier Request.
4. Create a Supplier Request, set its status to **Ready** and save. Its bot tab shows the run; open it to see the
   steps, the screenshot, the child run and the result. **Run now** on the record's bot tab or on a Bot starts one
   straight away.

The registry address, user and password are `bots-demo.registry-url`, `bots-demo.registry-user` and
`bots-demo.registry-password` (defaults: the local Desk address, `demo`, `registry-demo`).

Bots are documented in the framework's [bots page](../../docs/build/automation.mdx).

## How it was made

Like any app: `baobab app create "Bots Demo" --package com.example.botsdemo`, then the Supplier Request document in
the form builder (or `baobab document import`), which wrote its definition, `document/_SupplierRequest.java`,
`document/SupplierRequest.java` and `service/SupplierRequestService.java`. The bots, resources and hook are ordinary
classes in the app. Nothing about bots needs a different kind of app.

## Browser libraries and Baobab's jars

`baobab up` refuses an app that brings a different version of a jar Baobab already has. Playwright and Selenium
each bring small annotation jars in other versions, so the pom excludes Selenium's `org.jetbrains:annotations` and
pins `error_prone_annotations` to Baobab's version. A bot app that adds another library may need the same.

## Files

- Documents: `src/main/java/com/example/botsdemo/document`
- Services: `src/main/java/com/example/botsdemo/service`
- Bots, resources and the hook: `src/main/java/com/example/botsdemo`
- Document definitions: `src/main/resources/baobab/metadata` and `authoring`
- Tests: `src/test/java/com/example/botsdemo`, against a real Baobab server with `@BaobabAppTest`
