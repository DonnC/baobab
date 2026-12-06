"""Browser acceptance checks and screenshots on the CLI-owned import review site."""
import json
import base64
import uuid
from pathlib import Path
from urllib.request import Request, urlopen


def check_import_desk(workspace):
    from playwright.sync_api import sync_playwright, expect
    state = json.loads((workspace.state_dir / "engine.json").read_text())
    root = Path(state["log_path"]).parent.resolve()
    if root.parent != (workspace.config_dir / "test-runs").resolve() or not (root / "review.json").is_file():
        raise ValueError("Start an isolated review with baobab test import --review first")
    identity = Request("http://127.0.0.1:8080/api/testing/identity", headers={"Authorization": "Basic " + base64.b64encode(b"developer-client:developer-secret").decode()})
    with urlopen(identity, timeout=10) as response:
        if json.load(response).get("runId") != root.name:
            raise ValueError("Review server identity does not match the owned workspace")
    evidence = root / ("desk-import-" + uuid.uuid4().hex[:8])
    evidence.mkdir()
    suffix = uuid.uuid4().hex[:6]
    projects = evidence / "projects.csv"
    projects.write_text("project_name,start_date,status,description\n"
                        f"Office move {suffix},2026-12-06,Planning,Prepare the new office\n"
                        f"Website launch {suffix},2026-12-10,Planning,Publish the refreshed website\n"
                        f"Year-end review {suffix},2026-12-15,Planning,Review delivery and outcomes\n")
    steps = []
    with sync_playwright() as playwright:
        browser = playwright.chromium.launch()
        page = browser.new_page(viewport={"width": 1440, "height": 1000}, device_scale_factor=1.25)
        page_errors = []
        page.on("pageerror", lambda error: page_errors.append(str(error)))
        try:
            page.goto("http://127.0.0.1:4200/login")
            page.locator("#login-tenant").fill("default")
            page.locator("input[name=email]").fill("developer@baobab.local")
            page.locator("input[name=password]").fill("developer-secret")
            page.get_by_role("button", name="Sign in", exact=True).click()
            page.wait_for_url("**/desk/**", timeout=30000)
            page.goto("http://127.0.0.1:4200/desk/imports/Project")
            expect(page.get_by_role("heading", name="Import Project", exact=True)).to_be_visible()
            page.screenshot(path=str(evidence / "01-upload.png"))
            page.locator("input[type=file]").set_input_files(str(projects))
            page.get_by_role("button", name="Upload", exact=True).click()
            expect(page.get_by_label("Map project_name", exact=True)).to_be_visible(timeout=30000)
            page.screenshot(path=str(evidence / "02-mapping.png"))
            page.get_by_role("button", name="Check file", exact=True).click()
            expect(page.get_by_role("button", name="Start checked import", exact=True)).to_be_enabled(timeout=30000)
            page.screenshot(path=str(evidence / "03-preview.png"))
            page.get_by_role("button", name="Start checked import", exact=True).click()
            expect(page.get_by_text("Insert · Completed · 3 rows", exact=True)).to_be_visible(timeout=30000)
            expect(page.locator("tbody").get_by_text("Success", exact=False)).to_have_count(3)
            page.screenshot(path=str(evidence / "04-project-results.png"))
            steps.append({"document": "Project", "url": page.url, "rows": 3})
            tasks = evidence / "tasks.csv"
            tasks.write_text("subject,project,priority,due_date\n"
                             f"Book transport,Office move {suffix},High,2026-12-12\n"
                             f"Pack equipment,Office move {suffix},Medium,2026-12-13\n"
                             f"Review page copy,Website launch {suffix},High,2026-12-14\n")
            page.goto("http://127.0.0.1:4200/desk/imports/Task")
            page.locator("input[type=file]").set_input_files(str(tasks))
            page.get_by_role("button", name="Upload", exact=True).click()
            expect(page.get_by_label("Map subject", exact=True)).to_be_visible(timeout=30000)
            page.get_by_role("button", name="Check file", exact=True).click()
            expect(page.get_by_role("button", name="Start checked import", exact=True)).to_be_enabled(timeout=30000)
            page.get_by_role("button", name="Start checked import", exact=True).click()
            expect(page.get_by_text("Insert · Completed · 3 rows", exact=True)).to_be_visible(timeout=30000)
            page.screenshot(path=str(evidence / "05-task-results.png"))
            steps.append({"document": "Task", "url": page.url, "rows": 3})
            # The completed run remains available after a full page reload.
            page.reload()
            expect(page.get_by_text("Insert · Completed · 3 rows", exact=True)).to_be_visible(timeout=30000)
            if page_errors:
                raise ValueError("Desk raised a browser error; see browser-errors.json")
            (evidence / "result.json").write_text(json.dumps({"passed": True, "steps": steps}, indent=2) + "\n")
        except BaseException:
            page.screenshot(path=str(evidence / "failure.png"))
            (evidence / "browser-errors.json").write_text(json.dumps(page_errors))
            raise
        finally:
            browser.close()
    return evidence
