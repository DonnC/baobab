"""Selenium is this app's choice, not a Baobab SDK dependency."""
import logging
import os
import uuid
from pathlib import Path
from selenium import webdriver
from baobab_rpa import AutomationError, ValidationError
from selenium.webdriver.chrome.service import Service as ChromeService
from selenium.webdriver.edge.service import Service as EdgeService
from selenium.webdriver.firefox.service import Service as FirefoxService

LOG = logging.getLogger("browser-demo")


class BrowserProvider:
    def __init__(self, artifacts):
        self.artifacts = Path(artifacts)
        self.artifacts.mkdir(parents=True, exist_ok=True)

    def acquire(self):
        kind = os.getenv("BAOBAB_BOT_BROWSER_KIND", "chrome").lower()
        choices = {"chrome": (webdriver.ChromeOptions, webdriver.Chrome),
                   "edge": (webdriver.EdgeOptions, webdriver.Edge),
                   "firefox": (webdriver.FirefoxOptions, webdriver.Firefox)}
        if kind not in choices:
            raise ValidationError("INVALID_BROWSER", "BAOBAB_BOT_BROWSER_KIND must be chrome, edge or firefox")
        options_type, driver_type = choices[kind]
        options = options_type()
        if os.getenv("BAOBAB_BOT_HEADLESS", "true").lower() == "true":
            options.add_argument("-headless" if kind == "firefox" else "--headless=new")
        if os.getenv("BAOBAB_BOT_BROWSER"):
            options.binary_location = os.environ["BAOBAB_BOT_BROWSER"]
        arguments = dict(options=options)
        if os.getenv("BAOBAB_BOT_DRIVER_PATH"):
            service_type = {"chrome": ChromeService, "edge": EdgeService, "firefox": FirefoxService}[kind]
            arguments["service"] = service_type(executable_path=os.environ["BAOBAB_BOT_DRIVER_PATH"])
        driver = driver_type(**arguments)
        try:
            driver.set_page_load_timeout(30)
            driver.set_script_timeout(15)
            session = dict(driver=driver, sessionId=str(uuid.uuid4()))
            LOG.info("SESSION acquired %s / %s", session["sessionId"], kind)
            return session
        except Exception:
            driver.quit()
            raise

    def ensure_valid(self, session):
        if not session["driver"].window_handles:
            raise AutomationError("BROWSER_DISCONNECTED", "Browser disconnected; never assume cleanup or effects")

    def release(self, session):
        session["driver"].quit()
        LOG.info("SESSION closed %s", session["sessionId"])
