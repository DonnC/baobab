"""Opt-in, low-volume browser checks. Browser dependencies belong to this test environment."""
import argparse
import os
import sys
import threading
import unittest
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

from playwright.sync_api import sync_playwright, expect

PUBLIC_SITES = "--public-sites" in sys.argv or os.environ.get("BAOBAB_PUBLIC_SITES") == "1"


class Fixture(BaseHTTPRequestHandler):
    accounts = {}
    eod = True
    expired = False

    def do_GET(self):
        if self.path == "/":
            body = b'''<!doctype html><title>Synthetic CBS</title>
            <button id="lookup" onclick="fetch('/lookup').then(r=>r.text()).then(t=>result.textContent=t)">Lookup</button>
            <button id="create" onclick="fetch('/create',{method:'POST',headers:{'Idempotency-Key':'operation-001'}}).then(r=>r.text()).then(t=>result.textContent=t)">Create account</button>
            <button id="status" onclick="fetch('/status').then(r=>r.text()).then(t=>result.textContent=t)">Check availability</button>
            <output id="result"></output>'''
        elif self.path == "/status":
            body = ("CREDENTIAL_EXPIRED" if self.expired else "EOD" if self.eod else "AVAILABLE").encode()
        elif self.path == "/lookup":
            body = ("FOUND" if self.accounts else "NOT_FOUND").encode()
        else:
            self.send_error(404)
            return
        self.send_response(200)
        self.send_header("Content-Type", "text/html; charset=utf-8")
        self.end_headers()
        self.wfile.write(body)

    def do_POST(self):
        if self.path != "/create":
            self.send_error(404)
            return
        key = self.headers.get("Idempotency-Key")
        self.accounts.setdefault(key, "synthetic-account-001")
        # Simulate a target commit followed by an unreadable acknowledgement.
        self.send_response(503)
        self.end_headers()
        self.wfile.write(b"OUTCOME_UNKNOWN")

    def log_message(self, *args):
        pass


class BrowserScenarios(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.playwright = sync_playwright().start()
        executable = os.environ.get("BAOBAB_TEST_BROWSER")
        cls.browser = cls.playwright.chromium.launch(headless=True, executable_path=executable)

    @classmethod
    def tearDownClass(cls):
        cls.browser.close()
        cls.playwright.stop()

    def setUp(self):
        self.context = self.browser.new_context()
        self.page = self.context.new_page()
        self.page.set_default_timeout(15_000)

    def tearDown(self):
        if self._outcome.result.failures or self._outcome.result.errors:
            folder = Path(os.environ.get("BAOBAB_TEST_ARTIFACTS", ".baobab/automation-test-artifacts"))
            folder.mkdir(parents=True, exist_ok=True)
            self.page.screenshot(path=str(folder / (self._testMethodName + ".png")))
        self.context.close()

    def test_local_eod_credentials_and_uncertain_commit(self):
        Fixture.accounts, Fixture.eod, Fixture.expired = {}, True, False
        server = ThreadingHTTPServer(("127.0.0.1", 0), Fixture)
        thread = threading.Thread(target=server.serve_forever, daemon=True)
        thread.start()
        try:
            self.page.goto(f"http://127.0.0.1:{server.server_port}")
            self.page.locator("#status").click()
            expect(self.page.locator("output")).to_have_text("EOD")
            Fixture.eod = False
            self.page.locator("#status").click()
            expect(self.page.locator("output")).to_have_text("AVAILABLE")
            Fixture.expired = True
            self.page.locator("#status").click()
            expect(self.page.locator("output")).to_have_text("CREDENTIAL_EXPIRED")
            Fixture.expired = False
            self.page.locator("#lookup").click()
            expect(self.page.locator("output")).to_have_text("NOT_FOUND")
            self.page.locator("#create").click()
            expect(self.page.locator("output")).to_have_text("OUTCOME_UNKNOWN")
            self.page.locator("#lookup").click()
            expect(self.page.locator("output")).to_have_text("FOUND")
            self.assertEqual(len(Fixture.accounts), 1)
        finally:
            server.shutdown()
            server.server_close()
            thread.join(timeout=5)

    @unittest.skipUnless(PUBLIC_SITES, "Public sites are opt-in")
    def test_internet_login_invalid_then_valid_and_logout(self):
        self.page.goto("https://the-internet.herokuapp.com/login", wait_until="domcontentloaded")
        self.page.locator("#username").fill("synthetic-invalid")
        self.page.locator("#password").fill("wrong-password")
        self.page.locator("button[type=submit]").click()
        expect(self.page.locator("#flash")).to_contain_text("Your username is invalid")
        self.page.locator("#username").fill("tomsmith")
        self.page.locator("#password").fill("SuperSecretPassword!")
        self.page.locator("button[type=submit]").click()
        expect(self.page.locator("#flash")).to_contain_text("You logged into a secure area")
        self.page.get_by_role("link", name="Logout").click()
        expect(self.page.locator("#username")).to_be_visible()

    @unittest.skipUnless(PUBLIC_SITES, "Public sites are opt-in")
    def test_internet_dynamic_wait_alert_and_file_upload(self):
        self.page.goto("https://the-internet.herokuapp.com/dynamic_loading/1", wait_until="domcontentloaded")
        self.page.locator("#start button").click()
        expect(self.page.locator("#finish")).to_be_visible(timeout=20_000)
        expect(self.page.locator("#finish")).to_have_text("Hello World!")
        self.page.goto("https://the-internet.herokuapp.com/javascript_alerts", wait_until="domcontentloaded")
        self.page.once("dialog", lambda dialog: dialog.accept("synthetic-input"))
        self.page.get_by_role("button", name="Click for JS Prompt").click()
        expect(self.page.locator("#result")).to_have_text("You entered: synthetic-input")
        self.page.goto("https://the-internet.herokuapp.com/upload", wait_until="domcontentloaded")
        self.page.locator("#file-upload").set_input_files({"name": "baobab-synthetic.txt", "mimeType": "text/plain", "buffer": b"synthetic test only"})
        self.page.locator("#file-submit").click()
        expect(self.page.locator("#uploaded-files")).to_have_text("baobab-synthetic.txt")

    @unittest.skipUnless(PUBLIC_SITES, "Public sites are opt-in")
    def test_expand_login_and_logout(self):
        self.page.goto("https://practice.expandtesting.com/login", wait_until="domcontentloaded")
        self.page.locator("#username").fill("practice")
        self.page.locator("#password").fill("SuperSecretPassword!")
        self.page.get_by_role("button", name="Login", exact=True).click()
        expect(self.page.locator("#flash")).to_contain_text("You logged into a secure area")
        self.page.get_by_role("link", name="Logout", exact=True).click()
        expect(self.page.locator("#username")).to_be_visible()

    @unittest.skipUnless(PUBLIC_SITES, "Public sites are opt-in")
    def test_automation_exercise_search_details_and_temporary_cart(self):
        self.page.goto("https://www.automationexercise.com/products", wait_until="domcontentloaded")
        self.page.locator("#search_product").fill("Blue Top")
        self.page.locator("#submit_search").click()
        self.page.get_by_role("link", name="View Product").first.click()
        expect(self.page.locator(".product-information h2")).to_have_text("Blue Top")
        self.page.locator("button.cart").click()
        self.page.get_by_role("link", name="View Cart", exact=True).click()
        expect(self.page.locator("#cart_info_table")).to_contain_text("Blue Top")
        self.page.locator(".cart_quantity_delete").first.click()
        expect(self.page.locator("#empty_cart")).to_be_visible()


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--public-sites", action="store_true")
    args = parser.parse_args()
    if args.public_sites:
        os.environ["BAOBAB_PUBLIC_SITES"] = "1"
    unittest.main(argv=[__file__], verbosity=2)
