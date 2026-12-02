"""Opt-in browser check: the built Desk against an isolated test server, signed in through the real login page.

Screenshots are evidence for people; the assertions are what pass or fail the check.
"""
from __future__ import annotations

from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
import threading
from urllib.error import HTTPError
from urllib.request import Request, urlopen

HOP_BY_HOP = {"host", "connection", "keep-alive", "transfer-encoding", "content-length", "accept-encoding"}


def desk_assets(root: Path) -> Path:
    assets = root / "baobab-client" / "dist" / "baobab-client" / "browser"
    if not (assets / "index.html").is_file():
        raise ValueError("Build Desk first (baobab setup), then run the browser check")
    return assets


def serve_desk(assets: Path, backend: str) -> ThreadingHTTPServer:
    """Serves Desk on a free loopback port and forwards /api and /files to the backend, cookies included."""

    class Handler(SimpleHTTPRequestHandler):
        extensions_map = {**SimpleHTTPRequestHandler.extensions_map, ".js": "text/javascript", ".mjs": "text/javascript", ".css": "text/css"}

        def __init__(self, *args, **kwargs):
            super().__init__(*args, directory=str(assets), **kwargs)

        def log_message(self, *args):
            pass

        def do_GET(self):
            if self.path.startswith(("/api/", "/files/")):
                return self.forward()
            if self.path.startswith(("/desk", "/login")):
                self.path = "/index.html"
            return super().do_GET()

        def do_POST(self):
            self.forward(self.rfile.read(int(self.headers.get("Content-Length", 0))))

        do_PUT = do_POST

        def forward(self, data: bytes | None = None):
            headers = {k: v for k, v in self.headers.items() if k.lower() not in HOP_BY_HOP}
            request = Request(backend + self.path, data=data, headers=headers, method=self.command)
            try:
                response = urlopen(request, timeout=30)
            except HTTPError as failure:
                response = failure
            with response:
                body = response.read()
                self.send_response(response.status)
                for key, value in response.headers.items():
                    if key.lower() not in HOP_BY_HOP:
                        self.send_header(key, value)
                self.send_header("Content-Length", str(len(body)))
                self.end_headers()
                self.wfile.write(body)

    server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    return server


def check_desk(root: Path, backend: str, results: Path, *, record: tuple[str, str], bot: str) -> list[dict]:
    """Signs in and checks the Automation page and the bot tab beside a record that has runs."""
    try:
        from playwright.sync_api import expect, sync_playwright
    except ImportError:
        raise ValueError("The browser check needs Playwright: pip install 'baobab-cli[desk-test]' "
                         "and python -m playwright install chromium") from None
    server = serve_desk(desk_assets(root), backend)
    desk = f"http://127.0.0.1:{server.server_address[1]}"
    steps: list[dict] = []

    def step(name: str, screenshot: str | None = None):
        if screenshot:
            page.screenshot(path=str(results / screenshot), full_page=False)
        steps.append({"step": name, "command": ["browser"], "exit": 0, "expected_refusal": False, "passed": True,
                      "screenshot": screenshot, "stdout": "", "stderr": ""})

    try:
        with sync_playwright() as playwright:
            browser = playwright.chromium.launch()
            page = browser.new_page(viewport={"width": 1440, "height": 900}, device_scale_factor=1.5)
            try:
                _walk(page, desk, step, expect, record, bot)
            except Exception:
                page.screenshot(path=str(results / "desk-failure.png"))
                raise
            finally:
                browser.close()
    except Exception as failure:
        raise AssertionError(f"Desk check failed after {len(steps)} step(s): {failure}") from None
    finally:
        server.shutdown()
    return steps


def _walk(page, desk: str, step, expect, record: tuple[str, str], bot: str) -> None:
    page.goto(desk + "/login")
    page.locator("#login-tenant").fill("default")
    page.locator("input[name=email]").fill("developer@baobab.local")
    page.locator("input[name=password]").fill("developer-secret")
    page.get_by_role("button", name="Sign in").click()
    page.wait_for_url("**/desk/**", timeout=30_000)
    step("sign in through the login page")

    page.goto(desk + "/desk/automation")
    expect(page.get_by_role("heading", name="Automation")).to_be_visible(timeout=30_000)
    expect(page.locator("tbody").get_by_text(bot).first).to_be_visible(timeout=30_000)
    step("the Automation page lists runs", "desk-automation-runs.png")

    page.get_by_role("button", name="bots", exact=True).click()
    page.get_by_role("button", name="Add external bot").click()
    expect(page.get_by_text("Publish bot")).to_be_visible()
    step("operators can add an external bot", "desk-add-external-bot.png")

    document_type, name = record
    page.goto(f"{desk}/desk/app/{document_type}/{name}")
    show = page.locator("button[title='Show history and comments']")
    show.wait_for(timeout=30_000)
    show.click()
    page.get_by_role("button", name="Bot runs").click(timeout=30_000)
    expect(page.locator("app-document-automation").get_by_text(bot).first).to_be_visible(timeout=30_000)
    step("a record shows the bot runs about it", "desk-record-bot-runs.png")
