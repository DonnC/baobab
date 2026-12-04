"""Opt-in clone proof: native Playwright, standalone Java enrollment and external Selenium.

Uses published synthetic site data. Requires a running local stack, prebuilt Java
scaffold at .baobab/proof-external-java, browser paths and explicit login env vars.
Leaves the independent Selenium worker running and one native run paused for inspection.
"""
import json
import os
from pathlib import Path
import subprocess
import sys
import time
import uuid
from urllib.error import HTTPError
from urllib.parse import urlparse

from baobab_rpa import Client, Workflow, completed
from playwright.sync_api import sync_playwright, expect

ROOT = Path(__file__).resolve().parents[2]
PYTHON = ROOT / "baobab-apps/python-rpa-selenium"
sys.path.insert(0, str(PYTHON / "tools"))
from run_worker import authenticate
from worker_process import launch_worker, stop_worker


def wait(client, run_id, state, timeout=150):
    deadline=time.monotonic()+timeout
    while time.monotonic()<deadline:
        run=client.get_run(run_id)
        if run["state"]==state: return run
        if run["state"] in {"BLOCKED","STOPPED","COMPLETED","RECONCILING"}:
            raise AssertionError(f'{run_id}: expected {state}, got {run["state"]}: {run.get("reason")}')
        time.sleep(.5)
    raise AssertionError(f"Timed out waiting for {run_id}: {state}")


def main():
    address=os.environ.setdefault("BAOBAB_MANAGER_URL","http://127.0.0.1:8080")
    if urlparse(address).hostname not in {"127.0.0.1","localhost"}:
        raise SystemExit("This opt-in harness is for a local clone only")
    if not os.getenv("BAOBAB_BOT_USERNAME") or not os.getenv("BAOBAB_BOT_PASSWORD"):
        raise SystemExit("Set explicit demo username/password environment variables")
    os.environ.setdefault("BAOBAB_TENANT","default")
    token=authenticate()
    client=Client(address,os.environ["BAOBAB_TENANT"],token)
    principal=os.environ["BAOBAB_BOT_USERNAME"]
    descriptor=Workflow.load(PYTHON/"rpa.json")
    client.register(descriptor,principal)
    env=dict(os.environ,BAOBAB_TOKEN=token,BAOBAB_RESULT_SPOOL=str(PYTHON/".demo/refactor-spool"))
    process=launch_worker(env)
    key="sdk-refactor-"+str(uuid.uuid4())
    evidence={}
    java_process=None
    try:
        run=client.start(descriptor.name,descriptor.version,key,{"reviewSeconds":15,"simulateUncertain":True})
        run_id=run["id"]
        waiting=wait(client,run_id,"WAITING")
        assert waiting["outputs"]["login"]["sessionId"]==waiting["outputs"]["inspect"]["sessionId"]
        assert any(item["kind"]=="file" for item in waiting["evidence"])
        paused=client.pause(run_id)
        assert paused["state"]=="PAUSED"
        patched=client.update_data(run_id,paused["revision"],{"operatorNote":"Verified shared session; safe review boundary"})
        try:
            client.update_data(run_id,paused["revision"],{"stale":True})
            raise AssertionError("Stale revision was accepted")
        except HTTPError as error:
            assert error.code==409
        stop_worker(expected_pid=process.pid)
        process.wait(timeout=15)
        process=launch_worker(env)
        assert client.get_run(run_id)["data"]==patched["data"]
        client.resume(run_id)
        uncertain=wait(client,run_id,"RECONCILING")
        assert uncertain["checkpoint"]["externalWrites"] is False
        assert any(item["kind"]=="exception" for item in uncertain["evidence"])
        client.request(f"/api/automation/runs/{run_id}/reconcile",dict(effectConfirmed=True,
            result=completed("VERIFIED",{"externalWrites":False,"testVerified":True}),
            evidence="Synthetic demo checkpoint confirms no external writes; only public-site login and screenshot"))
        wait(client,run_id,"COMPLETED")
        evidence["selenium"]=run_id
        print("Selenium: shared session, File/ExceptionLog, pause/data revision fence, worker restart, resume/reconcile COMPLETED",flush=True)

        project=ROOT/".baobab/proof-external-java"
        spec=Workflow.load(project/"target/classes/rpa.json")
        client.register(spec,principal,runtime="java")
        libs=list((project/"runtime-lib").glob("*.jar"))
        assert len(libs)==4 and not any("spring" in lib.name or "baobab-core" in lib.name for lib in libs)
        java=next((ROOT/".tools/jdk").glob("*/bin/java.exe"))
        java_env=dict(env,BAOBAB_RESULT_SPOOL=str(project/".demo/spool"))
        with (project/"worker.log").open("ab") as output:
            nio_args=["-Djdk.net.unixdomain.tmpdir="+os.environ["BAOBAB_JAVA_NIO_TMPDIR"]] if os.getenv("BAOBAB_JAVA_NIO_TMPDIR") else []
            java_process=subprocess.Popen([str(java),*nio_args,"-cp",str(project/"target/classes")+os.pathsep+str(project/"runtime-lib/*"),
                "com.example.proof.Bot","--managed"],env=java_env,stdout=output,stderr=subprocess.STDOUT,
                creationflags=subprocess.CREATE_NO_WINDOW if os.name=="nt" else 0)
        external=client.start(spec.name,spec.version,key+"-java",{})
        wait(client,external["id"],"COMPLETED")
        evidence["externalJava"]=external["id"]
        print("Plain Java: operator enrollment and managed worker COMPLETED without Spring/server dependencies",flush=True)

        with sync_playwright() as playwright:
            browser=playwright.chromium.launch(headless=True,executable_path=os.environ["BAOBAB_BOT_BROWSER"])
            page=browser.new_page(viewport={"width":1440,"height":1000})
            page.goto("http://127.0.0.1:4200/login")
            page.locator("#login-tenant").fill(os.environ["BAOBAB_TENANT"])
            page.locator("#login-username").fill(principal)
            page.locator("#login-password").fill(os.environ["BAOBAB_BOT_PASSWORD"])
            page.get_by_role("button",name="Sign in",exact=True).click()
            page.wait_for_url("**/desk/**")
            page.goto("http://127.0.0.1:4200/desk/automation")
            expect(page.get_by_role("heading",name="Automation",exact=True)).to_be_visible()
            page.get_by_role("button",name="New run",exact=True).click()
            manifest=json.loads((ROOT/"baobab-apps/baobab-java-rpa-playwright/src/main/resources/baobab-app.json").read_text())
            identity=manifest["app_id"]+"@"+manifest["version"]
            page.locator("[name=workflow]").select_option(identity)
            page.locator("[name=instanceKey]").fill(key+"-native")
            page.locator("[name=input]").fill(json.dumps({"reviewSeconds":5,"simulateUncertain":False}))
            page.get_by_role("button",name="Submit",exact=True).click()
            inspector=page.get_by_role("complementary",name="Run details")
            expect(inspector.locator("p.font-mono")).to_be_visible()
            native_id=inspector.locator("p.font-mono").inner_text()
            completed_native=wait(client,native_id,"COMPLETED")
            assert completed_native["outputs"]["inspect"]["sharedSession"] is True
            evidence["nativeJava"]=native_id
            assert process.poll() is None
            browser.close()
            assert process.poll() is None
            print("Desk-submitted native Playwright: COMPLETED; closing Desk left Selenium worker alive",flush=True)

        practice=client.start(manifest["app_id"],manifest["version"],key+"-practice",{"reviewSeconds":300,"simulateUncertain":True})
        wait(client,practice["id"],"WAITING")
        client.pause(practice["id"])
        evidence["pausedPractice"]=practice["id"]
        evidence["workerPid"]=process.pid
        evidence["managementUrl"]=client.run_url(practice["id"])
        print(json.dumps(evidence,indent=2),flush=True)
    except BaseException:
        stop_worker(expected_pid=process.pid)
        raise
    finally:
        if java_process is not None:
            java_process.terminate()
            java_process.wait(timeout=15)


if __name__=="__main__": main()
