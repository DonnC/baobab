"""Bounded site operations. Live drivers never enter persisted checkpoints."""
import logging
import os
from datetime import datetime, timedelta, timezone
from pathlib import Path
from selenium.webdriver.common.by import By
from selenium.webdriver.support import expected_conditions as EC
from selenium.webdriver.support.ui import WebDriverWait
from baobab_rpa import completed, waiting, failed, ValidationError

LOG = logging.getLogger("browser-demo")
TARGET = "https://the-internet.herokuapp.com"
IMPLEMENTATIONS = ("login", "inspect", "review", "recovery", "finish")


def login(ctx):
    ctx.check_control()
    driver = ctx.resource["driver"]
    driver.get(TARGET + "/login")
    driver.find_element(By.ID, "username").send_keys("tomsmith")
    driver.find_element(By.ID, "password").send_keys("SuperSecretPassword!")
    driver.find_element(By.CSS_SELECTOR, "#login button[type=submit]").click()
    WebDriverWait(driver, 15).until(EC.url_to_be(TARGET + "/secure"))
    if "You logged into a secure area!" not in driver.find_element(By.ID, "flash").text:
        raise ValidationError("LOGIN_NOT_CONFIRMED", "Read-only login check did not confirm authentication")
    output = dict(sessionId=ctx.resource["sessionId"], url=driver.current_url, authenticated=True)
    ctx.save_checkpoint(dict(stage="signed_in", **output))
    LOG.info("LOGIN %s", output)
    return completed("SIGNED_IN", output)


def inspect(ctx):
    ctx.check_control()
    session = ctx.resource
    if session["sessionId"] != ctx.outputs["login"]["sessionId"]:
        raise ValidationError("SESSION_MISMATCH", "Session was not reused")
    driver = session["driver"]
    driver.refresh()
    WebDriverWait(driver, 15).until(EC.visibility_of_element_located((By.CSS_SELECTOR, "a[href='/logout']")))
    if driver.current_url != TARGET + "/secure":
        raise ValidationError("AUTHENTICATION_LOST", "Authenticated cookie did not survive reload")
    image = session["sessionId"] + "-secure.png"
    path = Path(os.environ["BAOBAB_BOT_ARTIFACTS"]) / image
    if not driver.save_screenshot(str(path)):
        raise ValidationError("SCREENSHOT_FAILED", "Selenium did not save the screenshot")
    evidence = ctx.attach_file(path, "Authenticated shared-session screenshot")
    return completed("SESSION_VERIFIED", dict(sessionId=session["sessionId"], sharedSession=True,
        authenticated=True, screenshot=image, fileId=evidence["reference"], url=driver.current_url))


def review(ctx):
    ctx.check_control()
    if ctx.checkpoint.get("stage") != "review_wait":
        seconds = int(ctx.input.get("reviewSeconds", 45))
        if not 5 <= seconds <= 300:
            return failed("INVALID_REVIEW_SECONDS", effect="none")
        wake = datetime.now(timezone.utc) + timedelta(seconds=seconds)
        ctx.save_checkpoint(dict(stage="review_wait", wakeAt=wake.isoformat()))
        return waiting(wake_at=wake.isoformat())
    return completed("REVIEWED", dict(reviewed=True))


def recovery(ctx):
    ctx.check_control()
    if ctx.input.get("simulateUncertain", True):
        ctx.log_exception("Browser demo: injected uncertainty", message="Synthetic recovery exercise; no external writes were performed. Verify the run checkpoint before reconciliation.")
        ctx.save_checkpoint(dict(stage="simulated_uncertainty", target=TARGET,
                                 externalWrites=False, sessionClosed=True))
        return failed("DEMO_UNCERTAIN", effect="unknown")
    return completed("VERIFIED", dict(externalWrites=False, simulated=False))


def finish(ctx):
    ctx.check_control()
    return completed("DONE", dict(sharedSession=ctx.outputs["inspect"]["sharedSession"],
                                  verified=ctx.outputs["recovery"], target=TARGET))
