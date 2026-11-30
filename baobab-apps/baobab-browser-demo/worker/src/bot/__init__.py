"""App-owned browser choice, public test credentials and explicit fault injection."""
import json
import logging
import os
import time
import uuid
from datetime import datetime, timedelta, timezone
from pathlib import Path
from urllib.error import HTTPError, URLError

from playwright.sync_api import sync_playwright
from baobab_rpa import Client, Worker, completed, waiting, failed

LOG = logging.getLogger("browser-demo")
TARGET = "https://the-internet.herokuapp.com"
IMPLEMENTATIONS = ("login", "inspect", "review", "recovery", "finish")


class BrowserProvider:
    def __init__(self, artifacts):
        self.artifacts = Path(artifacts)
        self.artifacts.mkdir(parents=True, exist_ok=True)

    def acquire(self):
        playwright = sync_playwright().start()
        try:
            browser = playwright.chromium.launch(
                headless=os.getenv("BAOBAB_BOT_HEADLESS", "true").lower() == "true",
                executable_path=os.getenv("BAOBAB_BOT_BROWSER") or None)
            context = browser.new_context()
            session = dict(playwright=playwright, browser=browser, context=context,
                           page=context.new_page(), sessionId=str(uuid.uuid4()))
            LOG.info("SESSION acquired %s", session["sessionId"])
            return session
        except Exception:
            playwright.stop()
            raise

    def ensure_valid(self, session):
        if not session["browser"].is_connected():
            raise RuntimeError("Browser disconnected; never assume its cleanup or effects")

    def release(self, session):
        try:
            session["context"].close()
            session["browser"].close()
        finally:
            session["playwright"].stop()
        LOG.info("SESSION closed %s", session["sessionId"])


def login(ctx):
    ctx.check_control()
    page = ctx.resource["page"]
    page.goto(TARGET + "/login", wait_until="domcontentloaded")
    page.locator("#username").fill("tomsmith")
    page.locator("#password").fill("SuperSecretPassword!")
    page.locator("#login button[type=submit]").click()
    page.wait_for_url("**/secure")
    assert "You logged into a secure area!" in page.locator("#flash").inner_text()
    output = dict(sessionId=ctx.resource["sessionId"], url=page.url, authenticated=True)
    ctx.save_checkpoint(dict(stage="signed_in", **output))
    LOG.info("LOGIN %s", json.dumps(output))
    return completed("SIGNED_IN", output)


def inspect(ctx):
    ctx.check_control()
    session = ctx.resource
    assert session["sessionId"] == ctx.outputs["login"]["sessionId"], "Session was not reused"
    page = session["page"]
    page.reload(wait_until="domcontentloaded")
    assert page.url == TARGET + "/secure", "Authenticated cookie did not survive reload"
    assert page.get_by_role("link", name="Logout").is_visible()
    image = session["sessionId"] + "-secure.png"
    page.screenshot(path=str(Path(os.environ["BAOBAB_BOT_ARTIFACTS"]) / image))
    evidence = ctx.attach_file(Path(os.environ["BAOBAB_BOT_ARTIFACTS"]) / image, "Authenticated shared-session screenshot")
    output = dict(sessionId=session["sessionId"], sharedSession=True, authenticated=True,
                  screenshot=image, fileId=evidence["reference"], url=page.url)
    LOG.info("SHARED SESSION VERIFIED %s", json.dumps(output))
    return completed("SESSION_VERIFIED", output)


def review(ctx):
    ctx.check_control()
    if ctx.checkpoint.get("stage") != "review_wait":
        seconds = int(ctx.input.get("reviewSeconds", 45))
        if not 5 <= seconds <= 300:
            return failed("INVALID_REVIEW_SECONDS", effect="none")
        wake = datetime.now(timezone.utc) + timedelta(seconds=seconds)
        ctx.save_checkpoint(dict(stage="review_wait", wakeAt=wake.isoformat()))
        LOG.info("REVIEW WINDOW %ss: pause safely in Desk; browser has been closed", seconds)
        return waiting(wake_at=wake.isoformat())
    return completed("REVIEWED", dict(reviewed=True))


def recovery(ctx):
    ctx.check_control()
    if ctx.input.get("simulateUncertain", True):
        ctx.log_exception("Browser demo: injected uncertainty", message="Synthetic recovery exercise; no external writes were performed. Verify the run checkpoint before reconciliation.")
        ctx.save_checkpoint(dict(stage="simulated_uncertainty", target=TARGET,
                                 externalWrites=False, sessionClosed=True))
        LOG.warning("INJECTED UNCERTAINTY: no external write; verify checkpoint and reconcile in Desk")
        return failed("DEMO_UNCERTAIN", effect="unknown")
    return completed("VERIFIED", dict(externalWrites=False, simulated=False))


def finish(ctx):
    ctx.check_control()
    return completed("DONE", dict(sharedSession=ctx.outputs["inspect"]["sharedSession"],
                                  verified=ctx.outputs["recovery"], target=TARGET))


def main():
    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(message)s")
    artifacts = os.environ.setdefault("BAOBAB_BOT_ARTIFACTS", str(Path.cwd() / ".demo/artifacts"))
    worker = Worker(Client(os.environ["BAOBAB_MANAGER_URL"], os.environ["BAOBAB_TENANT"],
                           os.environ["BAOBAB_TOKEN"]), os.environ["BAOBAB_RESULT_SPOOL"],
                    resource_providers={"browser-demo-public-site": BrowserProvider(artifacts)}, label="Browser Demo / Playwright",
                    implementations={"browser-demo." + name + "@1" for name in IMPLEMENTATIONS})
    handlers = dict(login=login, inspect=inspect, review=review, recovery=recovery, finish=finish)
    def observed(name):
        def execute(ctx):
            try:
                return handlers[name](ctx)
            except Exception:
                LOG.exception("STEP %s failed; SDK will retain uncertainty, not blindly retry", name)
                raise
        return execute
    LOG.info("Ready: workflow browser-demo / 1, fixed public test site %s", TARGET)
    while True:
        try:
            worker.deliver_pending()
            active = False
            for name in IMPLEMENTATIONS:
                receipt = worker.poll("browser-demo." + name + "@1", observed(name))
                if receipt:
                    LOG.info("STEP %s receipt=%s", name, receipt)
                    active = True
            if not active:
                time.sleep(1)
        except HTTPError as error:
            if error.code in (401, 403):
                raise RuntimeError("Worker token expired or grant denied; authenticate again") from error
            LOG.exception("Manager request failed; pending receipts remain durable")
            time.sleep(2)
        except (URLError, OSError):
            LOG.exception("Manager unavailable; will retry durable receipts without replaying effects")
            time.sleep(2)


if __name__ == "__main__":
    main()
