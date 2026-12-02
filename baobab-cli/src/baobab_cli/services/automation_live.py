"""Opt-in checks against real public practice sites, built for automation and scraping practice.

They stay small and polite: a handful of page loads, one browser, published test accounts only. Nothing here
writes to a real business system.
"""
from __future__ import annotations

from pathlib import Path
from uuid import uuid4

CATALOGUE = "https://books.toscrape.com/catalogue/page-{page}.html"
LOGIN = "https://the-internet.herokuapp.com/login"
PAGES = 3

SPLITTER = {"name": "live-catalogue", "version": "1", "start": "split", "title": "Read a catalogue in parts",
            "nodes": {"split": {"implementation": "split", "outcomes": {"READ": "done"}}}, "ends": ["done"]}
PAGE_READER = {"name": "live-catalogue-page", "version": "1", "start": "read", "title": "Read one catalogue page",
               "nodes": {"read": {"implementation": "read", "outcomes": {"READ": "done"}}}, "ends": ["done"]}
SIGN_IN = {"name": "live-sign-in", "version": "1", "start": "sign_in", "title": "Sign in to a practice site",
           "nodes": {"sign_in": {"implementation": "sign_in", "outcomes": {"SIGNED_IN": "done"}}}, "ends": ["done"]}


GUI_FORM = {"name": "live-gui-form", "version": "1", "start": "fill", "title": "Fill practice forms on screen",
            "description": "Needs a worker with a screen; a headless worker never takes it.",
            "nodes": {"fill": {"implementation": "fill", "outcomes": {"FILLED": "done"},
                               "options": {"requirements": ["gui"], "requiredOutput": [], "retries": 0, "retryDelaySeconds": 0}}},
            "ends": ["done"]}
PRACTICE = "https://the-internet.herokuapp.com"


def run_gui(check) -> None:
    """A bot that needs a visible browser: only a worker that says it has a screen may take its step."""
    from playwright.sync_api import sync_playwright
    from baobab_rpa import Client, Worker, Workflow, completed

    client = Client(check.host, "default", check.environment["BAOBAB_TOKEN"])
    check.register(GUI_FORM)
    step = Workflow(GUI_FORM).implementation("fill")
    run_id = check.rpa("start a bot that needs a screen", "start", GUI_FORM["name"], "--key", "gui-" + str(uuid4()))["id"]
    evidence = check.root / "live-evidence"
    evidence.mkdir(exist_ok=True)

    headless = Worker(client, check.root / "headless-spool", label="Headless worker")
    taken = headless.poll(step, lambda context: completed("FILLED", {}))
    assert taken is None, "A worker without a screen took a step that needs one"
    assert client.get_run(run_id)["state"] == "READY", "The run should still wait for a worker with a screen"
    check.steps.append({"step": "a headless worker leaves a GUI step alone", "command": ["python sdk worker"], "exit": 0,
                        "expected_refusal": False, "passed": True, "stdout": "", "stderr": ""})

    with sync_playwright() as playwright:
        # A real window, slowed down so a person can follow it.
        browser = playwright.chromium.launch(headless=False, slow_mo=350)

        def fill(context):
            page = browser.new_page(viewport={"width": 1280, "height": 800})
            try:
                done = {}
                page.goto(PRACTICE + "/checkboxes")
                for box in page.locator("#checkboxes input").all():
                    if not box.is_checked():
                        box.check()
                done["checkboxes"] = page.locator("#checkboxes input:checked").count()
                context.check_control()
                page.goto(PRACTICE + "/dropdown")
                page.select_option("#dropdown", "2")
                done["dropdown"] = page.locator("#dropdown option:checked").inner_text()
                page.goto(PRACTICE + "/inputs")
                page.locator("input[type=number]").fill("42")
                done["number"] = page.locator("input[type=number]").input_value()
                page.goto(PRACTICE + "/key_presses")
                page.locator("#target").click()
                page.keyboard.press("B")
                page.wait_for_function("document.querySelector('#result').innerText.length > 0")
                done["key"] = page.locator("#result").inner_text()
                context.check_control()
                page.goto(PRACTICE + "/dynamic_controls")
                page.get_by_role("button", name="Remove").click()
                page.locator("#message").wait_for()
                done["dynamic"] = page.locator("#message").inner_text()
                shot = evidence / f"gui-form-{uuid4()}.png"
                page.screenshot(path=str(shot))
                context.attach_file(shot, "Practice forms, filled on screen")
                return completed("FILLED", done)
            finally:
                page.close()

        screen = Worker(client, check.root / "gui-spool", label="Worker with a screen", environment=["gui"])
        check.wait_for("a worker with a screen fills the forms in a visible browser",
                       lambda: (screen.poll(step, fill), client.get_run(run_id)["state"] == "COMPLETED")[1], seconds=120)
        browser.close()
    filled = check.rpa("the GUI bot recorded what it did", "status", run_id)["outputs"]["fill"]
    assert filled["checkboxes"] == 2 and filled["dropdown"] == "Option 2" and filled["number"] == "42", f"Unexpected {filled}"
    assert filled["key"] == "You entered: B" and "gone" in filled["dynamic"], f"Unexpected {filled}"


def run_live(check) -> None:
    """`check` is the automation check in progress: its server, CLI helpers and report."""
    try:
        from playwright.sync_api import sync_playwright
    except ImportError:
        raise ValueError("Live checks need Playwright: pip install 'baobab-cli[desk-test]' "
                         "and python -m playwright install chromium") from None
    from baobab_rpa import Client, Worker, Workflow, completed, failed, waiting

    client = Client(check.host, "default", check.environment["BAOBAB_TOKEN"])
    for descriptor in (SPLITTER, PAGE_READER, SIGN_IN):
        check.register(descriptor)
    evidence = check.root / "live-evidence"
    evidence.mkdir(exist_ok=True)

    with sync_playwright() as playwright:
        browser = playwright.chromium.launch()

        def split(context):
            # The same child keys on every visit, so resuming never starts the work twice.
            parts = [context.start_bot(PAGE_READER["name"], f"{context.run_id}:page-{page}", {"page": page})
                     for page in range(1, PAGES + 1)]
            runs = [client.get_run(part["id"]) for part in parts]
            if not all(run["state"] == "COMPLETED" for run in runs):
                return waiting(event_key="children")
            pages = [run["outputs"]["read"] for run in runs]
            return completed("READ", {"pages": len(pages), "books": sum(p["books"] for p in pages),
                                      "cheapest": min(p["cheapest"] for p in pages)})

        def read(context):
            page = browser.new_page()
            try:
                page.goto(CATALOGUE.format(page=context.input["page"]), timeout=30_000)
                prices = [float(text.strip().lstrip("£").lstrip("Â£")) for text in page.locator("p.price_color").all_inner_texts()]
                if not prices:
                    return failed("NO_BOOKS_FOUND", effect="none")
                shot = evidence / f"page-{context.input['page']}-{uuid4()}.png"
                page.screenshot(path=str(shot))
                context.attach_file(shot, f"Catalogue page {context.input['page']}")
                return completed("READ", {"books": len(prices), "cheapest": min(prices)})
            finally:
                page.close()

        def sign_in(context):
            page = browser.new_page()
            try:
                page.goto(LOGIN, timeout=30_000)
                page.fill("#username", "tomsmith")  # The site's published practice account.
                page.fill("#password", "SuperSecretPassword!")
                page.click("button[type=submit]")
                page.wait_for_url("**/secure", timeout=30_000)
                return completed("SIGNED_IN", {"message": page.locator("#flash").inner_text().splitlines()[0].strip()})
            finally:
                page.close()

        worker = Worker(client, check.root / "live-spool", label="Live practice-site worker")
        steps = {Workflow(SPLITTER).implementation("split"): split, Workflow(PAGE_READER).implementation("read"): read,
                 Workflow(SIGN_IN).implementation("sign_in"): sign_in}

        catalogue = check.rpa("start a bot that reads a real catalogue in parts", "start", SPLITTER["name"],
                              "--key", "live-" + str(uuid4()))["id"]
        signing_in = check.rpa("start a bot that signs in to a real practice site", "start", SIGN_IN["name"],
                               "--key", "live-" + str(uuid4()))["id"]

        def progress():
            for implementation, handler in steps.items():
                worker.poll(implementation, handler)
            return all(client.get_run(run)["state"] == "COMPLETED" for run in (catalogue, signing_in))

        check.wait_for("live bots finish against public practice sites", progress, seconds=120)
        browser.close()

    result = check.rpa("the catalogue run gathered every page", "status", catalogue)["outputs"]["split"]
    assert result["pages"] == PAGES and result["books"] == 20 * PAGES and result["cheapest"] > 0, f"Unexpected catalogue result {result}"
    pages = check.rpa("each page was read by the page bot", "list", "--parent", catalogue)
    assert len(pages) == PAGES and {page["workflow"] for page in pages} == {PAGE_READER["name"]}, f"Page runs: {pages}"
    shots = [item for page in pages for item in client.get_run(page["id"])["evidence"] if item["kind"] == "file"]
    assert len(shots) == PAGES, "Each page run should keep its screenshot as evidence"
    message = check.rpa("the sign-in bot reached the secure area", "status", signing_in)["outputs"]["sign_in"]["message"]
    assert "logged into a secure area" in message, f"Unexpected sign-in message {message!r}"
