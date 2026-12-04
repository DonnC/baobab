"""Opt-in local live demonstration. Restarts ONLY the CLI-owned local backend."""
import json
import os
from pathlib import Path
import subprocess
import sys
import time
from urllib.error import HTTPError
from urllib.request import Request, build_opener

from playwright.sync_api import sync_playwright, expect
from baobab_rpa import Client, Workflow

ROOT = Path(__file__).resolve().parents[2]
APP = ROOT / "baobab-apps/python-rpa-selenium"
sys.path.insert(0, str(APP / "tools"))
from run_worker import authenticate, NoRedirect
from demo_checks import wait_for_state
from worker_process import launch_worker, stop_worker

ARTIFACTS = APP / ".demo"
ARTIFACTS.mkdir(exist_ok=True)
os.environ["BAOBAB_BOT_ARTIFACTS"] = str(ARTIFACTS / "artifacts")
os.environ["BAOBAB_RESULT_SPOOL"] = str(ARTIFACTS / "spool")
TOKEN = authenticate()
CLIENT = Client(os.environ["BAOBAB_MANAGER_URL"], os.environ["BAOBAB_TENANT"], TOKEN)
WORKFLOW = Workflow.load(APP / "rpa.json")
CLIENT.register(WORKFLOW, os.environ.get("BAOBAB_BOT_USERNAME", "developer@baobab.local"))


def read(run_id):
    return CLIENT.request("/api/automation/runs/" + run_id)


def wait_state(run_id, state, timeout=120, previous=()):
    return wait_for_state(lambda: read(run_id), state, timeout=timeout, previous=previous)


def worker():
    env = dict(os.environ, BAOBAB_TOKEN=CLIENT.token, PYTHONUNBUFFERED="1")
    return launch_worker(env)


def stop(process):
    stop_worker(expected_pid=process.pid)
    process.wait(timeout=15)


def submit(page, key, uncertain=True):
    page.get_by_role("button", name="New run", exact=True).click()
    page.locator("[name=workflow]").select_option(WORKFLOW.name + "@" + WORKFLOW.version)
    page.locator("[name=instanceKey]").fill(key)
    page.locator("[name=input]").fill(json.dumps(dict(reviewSeconds=20, simulateUncertain=uncertain)))
    page.get_by_role("button", name="Submit", exact=True).click()
    expect(page.locator("[name=instanceKey]")).to_have_count(0)
    return page.locator("app-automation aside p.font-mono").inner_text()


def refresh(page):
    page.get_by_role("button", name="Refresh automation").click()
    expect(page.get_by_role("button", name="Refresh automation")).to_be_enabled()


def control(page, label):
    detail = page.locator("app-automation aside")
    detail.get_by_role("button", name=label, exact=True).click()
    confirm_action(page)


def confirm_action(page):
    detail = page.locator("app-automation aside")
    detail.get_by_role("button", name="Confirm", exact=True).click()
    expect(detail.get_by_role("button", name="Confirm", exact=True)).to_have_count(0)
    expect(page.get_by_role("button", name="Refresh automation")).to_be_enabled()


handed_off = False
process = worker()
try:
    with sync_playwright() as pw:
        leave_open = os.getenv("BAOBAB_DEMO_LEAVE_OPEN") == "1"
        browser = pw.chromium.launch(headless=not leave_open, executable_path=os.environ.get("BAOBAB_BOT_BROWSER"))
        context = browser.new_context(viewport={"width": 1440, "height": 1000})
        page = context.new_page()
        page.goto("http://127.0.0.1:4200/login")
        page.locator("#login-tenant").fill(os.environ["BAOBAB_TENANT"])
        page.locator("#login-username").fill(os.environ["BAOBAB_BOT_USERNAME"])
        page.locator("#login-password").fill(os.environ["BAOBAB_BOT_PASSWORD"])
        page.get_by_role("button", name="Sign in", exact=True).click()
        page.wait_for_url("**/desk/**")
        page.goto("http://127.0.0.1:4200/desk/automation")
        expect(page.get_by_role("heading", name="Automation", exact=True)).to_be_visible()
        run_id = os.getenv("BAOBAB_DEMO_RECOVER_RUN")
        if run_id:
            no_effect_evidence = os.environ["BAOBAB_DEMO_NO_EFFECT_EVIDENCE"].strip()
            if not no_effect_evidence:
                raise ValueError("A verified no-effect explanation is required to recover an existing run")
            page.locator("tbody button").filter(has_text=run_id).click()
            detail = page.locator("app-automation aside")
            detail.get_by_role("button", name="Reconcile effect", exact=True).click()
            detail.locator("[name=evidence]").fill(no_effect_evidence)
            confirm_action(page)
            print("PASS Desk no-effect reconciliation of original selector failure; same run retried", flush=True)
        else:
            run_id = submit(page, "live-recovery-" + str(time.time_ns()))
        run = wait_state(run_id, "WAITING")
        assert run["node"] == "review" and run.get("resource") is None
        assert run["outputs"]["login"]["sessionId"] == run["outputs"]["inspect"]["sessionId"]
        refresh(page)
        control(page, "Pause")
        paused = wait_state(run_id, "PAUSED")
        refresh(page)
        page.screenshot(path=str(ARTIFACTS / "01-paused.png"), full_page=True)
        print("PASS login + inspect: same authenticated browser session; Desk PAUSED", flush=True)
        stop(process)
        command = "from baobab_cli.services.local_runtime import restart_local_engine; from baobab_cli.services.workspace import resolve_workspace; restart_local_engine(resolve_workspace())"
        subprocess.run([str(ROOT / "baobab-cli/.venv/Scripts/python.exe"), "-c", command],
                       cwd=ROOT, check=True, timeout=180)
        CLIENT.token = authenticate()
        restored = read(run_id)
        assert restored["state"] == "PAUSED" and restored["outputs"] == paused["outputs"]
        assert restored["checkpoint"] == paused["checkpoint"]
        print("PASS backend + worker restart: paused run, outputs and checkpoint preserved", flush=True)
        # The local backend's sessions are in memory; sign in again through the real UI.
        page.goto("http://127.0.0.1:4200/login")
        page.locator("#login-tenant").fill(os.environ["BAOBAB_TENANT"])
        page.locator("#login-username").fill(os.environ["BAOBAB_BOT_USERNAME"])
        page.locator("#login-password").fill(os.environ["BAOBAB_BOT_PASSWORD"])
        page.get_by_role("button", name="Sign in", exact=True).click()
        page.wait_for_url("**/desk/**")
        page.goto("http://127.0.0.1:4200/desk/automation")
        page.locator("tbody button").filter(has_text=run_id).click()
        process = worker()
        control(page, "Resume")
        run = wait_state(run_id, "RECONCILING")
        assert run["node"] == "recovery" and run["checkpoint"]["externalWrites"] is False
        refresh(page)
        page.screenshot(path=str(ARTIFACTS / "02-reconciling.png"), full_page=True)
        detail = page.locator("app-automation aside")
        detail.get_by_role("button", name="Reconcile effect", exact=True).click()
        detail.locator("[name=evidence]").fill("Demo checkpoint inspected: no external writes; shared-session screenshot verified; browser closed before review.")
        detail.locator("[name=outcome]").fill("VERIFIED")
        detail.locator("[name=verifiedOutput]").fill('{"externalWrites":false,"operatorVerified":true}')
        confirm_action(page)
        completed = wait_state(run_id, "COMPLETED", previous=("RECONCILING",))
        artifact = next(item for item in completed["evidence"] if item["kind"] == "file")
        exception = next(item for item in completed["evidence"] if item["kind"] == "exception")
        media = CLIENT.get_document("File",artifact["reference"])
        assert media["is_private"] is True
        request = Request(CLIENT.base_url + "/api/core/files/" + artifact["reference"] + "/download",
                          headers={"Authorization":"Bearer " + CLIENT.token,"X-Baobab-Tenant":CLIENT.tenant})
        with build_opener(NoRedirect).open(request,timeout=30) as response:
            assert response.read(8) == b"\x89PNG\r\n\x1a\n"
        deadline = time.monotonic() + 30
        while True:
            try:
                log = CLIENT.get_document("ExceptionLog",exception["reference"])
                break
            except HTTPError as error:
                if error.code != 404 or time.monotonic() >= deadline: raise
                time.sleep(.2)
        assert str(log["reference_id"]) == run_id and log["source"] == "automation"
        print("PASS normal private File upload/download + linked asynchronous ExceptionLog",flush=True)
        refresh(page)
        for item in detail.locator("details").all():
            item.evaluate("element => element.open = true")
        page.screenshot(path=str(ARTIFACTS / "03-completed.png"), full_page=True)
        print("PASS Desk resume + evidence-based reconciliation -> COMPLETED", flush=True)
        # Also prove stopping is not completing or rolling back a run.
        stop_id = submit(page, "live-stop-" + str(time.time_ns()), uncertain=False)
        wait_state(stop_id, "WAITING")
        refresh(page)
        control(page, "Stop")
        wait_state(stop_id, "STOPPED")
        print("PASS Desk stop at a safe boundary -> STOPPED", flush=True)
        evidence = dict(recoveryRun=run_id, stoppedRun=stop_id, target="https://the-internet.herokuapp.com/login",
                        sameSession=True, backendRestart=True, workerRestart=True, privateFileId=artifact["reference"], exceptionLogId=exception["reference"], completed=completed)
        (ARTIFACTS / "verification.json").write_text(json.dumps(evidence, indent=2))
        if leave_open:
            demo_id = submit(page, "try-it-yourself-" + str(time.time_ns()))
            wait_state(demo_id, "WAITING")
            refresh(page)
            control(page, "Pause")
            wait_state(demo_id, "PAUSED")
            refresh(page)
            # Close the complete Desk browser, not just a tab, then authenticate in a fresh one.
            context.close()
            browser.close()
            assert process.poll() is None, "Closing Desk stopped the independent worker"
            browser = pw.chromium.launch(headless=False, executable_path=os.environ.get("BAOBAB_BOT_BROWSER"))
            context = browser.new_context(viewport={"width":1440,"height":1000})
            page = context.new_page()
            page.goto("http://127.0.0.1:4200/login")
            page.locator("#login-tenant").fill(os.environ["BAOBAB_TENANT"])
            page.locator("#login-username").fill(os.environ["BAOBAB_BOT_USERNAME"])
            page.locator("#login-password").fill(os.environ["BAOBAB_BOT_PASSWORD"])
            page.get_by_role("button", name="Sign in", exact=True).click()
            page.wait_for_url("**/desk/**")
            page.goto("http://127.0.0.1:4200/desk/automation")
            page.locator("tbody tr").filter(has_text=demo_id).click()
            assert read(demo_id)["state"] == "PAUSED"
            (ARTIFACTS / "handoff.json").write_text(json.dumps(dict(runId=demo_id, state="PAUSED",
                url="http://127.0.0.1:4200/desk/automation", workerPid=process.pid), indent=2))
            page.screenshot(path=str(ARTIFACTS / "04-your-paused-run.png"), full_page=True)
            handed_off = True
            print("PASS closing and reopening Desk leaves the worker running and the paused run manageable", flush=True)
            print("READY FOR YOU: paused run " + demo_id + "; worker is independent of Desk. Stop it explicitly with tools/worker_process.py stop.", flush=True)
            page.wait_for_event("close", timeout=0)
        if browser.is_connected():
            context.close()
            browser.close()
finally:
    if process.poll() is None and not handed_off:
        stop(process)
