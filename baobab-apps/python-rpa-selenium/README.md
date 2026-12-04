# Standalone Python Selenium RPA

A normal Python project, not an installed Baobab Java app. It runs independently,
or connects to Baobab for dispatch, controls, evidence and reporting. Closing Desk
does not stop its process. Only published synthetic credentials are used against
https://the-internet.herokuapp.com/login.

## Run Independently

From this directory, create a virtual environment and install the workspace SDK:

```sh
python -m venv .venv
# Activate .venv using your shell's activation command.
python -m pip install -r requirements-dev.txt
run-bot
```

The default is standalone: no manager connection or token. Snapshots, evidence and
locks live in `.demo/`; protect this private directory and do not commit it.
Use `run-bot --resume RUN_UUID` to reopen a waiting run. A crash during an effect
requires reconciliation, not blind replay. Local account locks coordinate only
processes sharing the same resource directory, not arbitrary machines.

Install Chrome, Edge or Firefox. `BAOBAB_BOT_BROWSER_KIND` selects one;
`BAOBAB_BOT_HEADLESS=false` enables GUI. Optional `BAOBAB_BOT_BROWSER` and
`BAOBAB_BOT_DRIVER_PATH` select pre-provisioned browser/driver executables.
Otherwise Selenium Manager may need network access to resolve a driver.

## Connect to Baobab

Enable automation on the manager. With an operator token in `BAOBAB_TOKEN`:

```sh
baobab rpa register rpa.json --principal YOUR_WORKER_USER --runtime python
```

Enrollment is operator-approved and tenant-scoped; a worker cannot grant itself
access. Set `BAOBAB_MANAGER_URL`, `BAOBAB_TENANT` and `BAOBAB_RESULT_SPOOL` to a
private directory, then run `python tools/worker_process.py start`.
It prompts for credentials if no token is supplied. `status` and `stop` operate
only this independent sample process. Use a service supervisor in production;
token renewal and fleet supervision are not provided by this sample.

Submit `browser-demo / 1` in Desk with a unique business key and:

```json
{"reviewSeconds":45,"simulateUncertain":false}
```

Set `simulateUncertain` to true for the deliberate recovery exercise. Pause at
the review boundary after browser cleanup. Managed screenshots become private
Baobab Files, and exception evidence links to normal ExceptionLog records.
Standalone evidence remains local; snapshots are not automatically imported.

## Follow the Code

- `rpa.json` owns the workflow version once; all implementation IDs derive from it.
- `src/bot/browser.py` owns Selenium acquisition, validation and cleanup.
- `src/bot/steps.py` contains login, shared-session inspection, wait and recovery.
- `src/bot/worker.py` selects standalone or managed execution.
- `../../sdk/python/rpa` is the canonical SDK; bot sources contain no SDK copies.
- `tools/worker_process.py` keeps worker lifecycle independent of Desk.

Use finite runs per business item. A continuously running worker or scheduled
submission does not require an infinite step. Supply opaque, authorized account
references through `resourceKeyInput` when building multi-account workflows;
never put passwords in resource keys or checkpoints.

## Verify

```sh
python -m unittest discover -s tests -v
python tools/test_browser.py --live --kind chrome
```

The live Selenium test uses the public site; its File registration is stubbed.
`../../scripts/automation/refactor_live.py` is the opt-in real API/Desk proof and
requires explicit local credentials, provisioned browsers and `.[desk-test]`.
Playwright in that optional dependency drives Desk tests, not the Python bot.

## Follow up urgent Tasks

`task-follow-up.json` is a second bot served by the same worker. Every minute, its polling trigger starts one run per
open Task with priority High, and the bot comments on that Task over REST with the worker's identity. It needs the
Task app in Baobab; without it the trigger stays idle.

```bash
baobab rpa register task-follow-up.json --principal WORKER_USER --runtime python
```

The worker serves both bots once `task-follow-up.json` is registered. Each comment carries its run id, and a retried
step finds that comment instead of writing another.
