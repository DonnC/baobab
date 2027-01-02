# Bots Demo

An example app with three bots that work on a sample web page: one written with Playwright, one with Selenium, and one
that lets the workspace's AI work the page. It
shows the framework's bot API, not a real integration.

| Part | What it is |
|---|---|
| **Supplier Request** | A document to register a supplier, with its generated `SupplierRequest` class and `SupplierRequestService`. Setting its status to **Ready** starts the first bot |
| **Sample Supplier Registry** | A public page at `/bots-demo/registry` standing in for another system: sign in, register, look up. It stores nothing |
| `register-supplier` | Playwright. Signs in, registers the supplier, keeps a screenshot, starts `check-supplier` and waits for its answer, then saves the reference on the request |
| `check-supplier` | Selenium. Looks the supplier up on the registry (three tries) and answers `found`. Started from a request's bot tab, it checks that request |
| `ai-register-supplier` | Playwright and AI. Gets the same registration done by giving the workspace's model the goal and letting it work the page one checked move at a time (see below). Started from a request's bot tab with **Run now** |
| `PlaywrightBrowser`, `SeleniumBrowser` | Resources: each opens a browser for a run, using the Bot's **Browser** and **Headless** settings, and closes it when the run ends or waits |
| `SupplierRequestHooks` | Starts `register-supplier` when a request becomes Ready, keyed by the request's name |

## Run it

1. Install the app: `baobab app install bots-demo`, then start Baobab with `baobab up`.
2. Playwright downloads its browser on first use. Selenium needs Chrome installed (or set **Browser** on the
   `check-supplier` Bot to Edge, Firefox or Safari). Selenium Manager looks up the right driver online each time; to
   use only drivers already downloaded, put `offline = true` in `~/.cache/selenium/se-config.toml` (or start Baobab
   with `SE_OFFLINE=true`).
3. In Desk, open **Bots** in the sidebar, then each bot, and set **Run as** to a user that may read and write Supplier Request.
4. Create a Supplier Request, set its status to **Ready** and save. Its bot tab shows the run; open it to see the
   steps, the screenshot, the child run and the result. **Run now** on the record's bot tab or on a Bot starts one
   straight away.

For `ai-register-supplier`, turn on AI in **AI Settings**. It uses a few thousand tokens a run, counted against the
Run as user's and the workspace's AI limits.

The registry address, user and password are `bots-demo.registry-url`, `bots-demo.registry-user` and
`bots-demo.registry-password` (defaults: the local Desk address, `demo`, `registry-demo`).

Bots are documented in the framework's [bots page](../../docs/build/automation.mdx).

## The AI bot

`ai-register-supplier` has no selectors for the form. `PagePilot` gives the model the goal, and the page as a person
sees it: the visible fields, buttons and text. It then runs the model's answer, one move at a time:

- The model never sees the registry password. It types `{{password}}`, and the pilot fills it in. (The sample page
  prints its demo sign-in as a hint; a real site wouldn't.)
- Each move must be `fill`, `click`, `done` or `give_up`, on an element that is on the page now. Anything else is
  refused and the model is told why.
- "Done" counts only when the page shows a reference. The reference is read from the page, never taken from the
  model's words, and check-supplier still confirms it.
- After 12 moves it stops. A failed attempt goes to **Needs checking**, with `ai-moves.txt` and a screenshot per move
  on the run.

`Screen` and `Decider` keep it testable: `PagePilotTest` runs the pilot on a fake page with a scripted model, with no
browser and no tokens.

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
- Bots: `bot/`; browser resources: `browser/`; the AI pilot: `ai/`; the registry and saving results: `registry/`;
  the hook: `hooks/` (all under `src/main/java/com/example/botsdemo`)
- Document definitions: `src/main/resources/baobab/metadata` and `authoring`
- Tests: `src/test/java/com/example/botsdemo`; `AppStartsTest` runs against a real Baobab server with `@BaobabAppTest`
