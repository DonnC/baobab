"""End-to-end automation check: an isolated server driven only through `baobab rpa` commands.

One run exercises the CLI and the server together. Results stay in .baobab/test-runs/<id>/.
"""
from __future__ import annotations

import json
import os
from pathlib import Path
import socket
import subprocess
import sys
import time
from urllib.error import HTTPError
from urllib.request import Request, urlopen
from uuid import uuid4

from baobab_cli.services.call_testing import prepare_calls
from baobab_cli.services.java_runtime import workspace_java_args
from baobab_cli.services.load_testing import (await_isolated_server, isolated_settings, launch_isolated_server,
                                              stop_owned_process)
from baobab_cli.services.maven import build_modules
from baobab_cli.services.postgres_testing import OwnedPostgres
from baobab_cli.services.workspace import Workspace

SCAN_INTERVAL_MS = 200
WORKFLOW = {
    "name": "cli-check",
    "version": "1",
    "start": "review",
    "nodes": {"review": {"implementation": "review", "outcomes": {"DONE": "done"}}},
    "ends": ["done"],
}
# Another bot with no worker: its queued runs must never delay the first bot's work.
BACKLOG = {**WORKFLOW, "name": "cli-backlog"}
BACKLOG_RUNS = 300
CLAIM_SECONDS = 15


class Check:
    """Runs `baobab rpa ...` as a separate process and records each step without the token."""

    def __init__(self, workspace: Workspace, root: Path, host: str, token: str):
        self.workspace, self.root, self.host = workspace, root, host
        self.environment = {**os.environ, "BAOBAB_TOKEN": token, "BAOBAB_NO_COMMAND": "1"}
        self.steps: list[dict] = []

    def rpa(self, name: str, *args: str, expect_failure: bool = False, token_env: str = "BAOBAB_TOKEN", record: bool = True) -> dict | str:
        command = [sys.executable, str(self.workspace.root / "baobab-cli" / "baobab.py"), "rpa", *args,
                   "--url", self.host, "--token-env", token_env]
        completed = subprocess.run(command, cwd=self.workspace.root, env=self.environment, capture_output=True,
                                   text=True, encoding="utf-8", errors="replace", timeout=120, check=False)
        step = {"step": name, "command": ["baobab", "rpa", *args], "exit": completed.returncode,
                "expected_refusal": expect_failure, "passed": False,
                "stdout": completed.stdout[-4000:], "stderr": completed.stderr[-4000:]}
        if record or completed.returncode:
            self.steps.append(step)
        if "Traceback" in completed.stderr:
            raise AssertionError(f"{name}: the CLI crashed instead of reporting an error")
        if expect_failure:
            if completed.returncode == 0:
                raise AssertionError(f"{name}: expected the CLI to refuse, but it succeeded")
            step["passed"] = True
            return completed.stderr
        if completed.returncode:
            raise AssertionError(f"{name}: exit {completed.returncode}: {completed.stderr.strip()}")
        step["passed"] = True
        return json.loads(completed.stdout) if completed.stdout.lstrip()[:1] in ("{", "[") else completed.stdout

    def scenario(self) -> None:
        descriptor = self.root / "workflow.json"
        descriptor.write_text(json.dumps(WORKFLOW, indent=2), encoding="utf-8")
        key = "cli-check-" + str(uuid4())

        self.rpa("register the workflow", "register", str(descriptor), "--principal", "developer@baobab.local")
        run = self.rpa("start a run", "start", str(descriptor), "--key", key, "--inputs", '{"source": "cli"}')
        run_id = run["id"]
        again = self.rpa("same business key returns the same run", "start", str(descriptor), "--key", key,
                         "--inputs", '{"source": "cli"}')
        assert again["id"] == run_id, "A repeated business key started a second run"
        self.rpa("conflicting input for the same key is refused", "start", str(descriptor), "--key", key,
                 "--inputs", '{"source": "other"}', expect_failure=True)

        paused = self.rpa("pause the run", "control", run_id, "pause")
        assert paused["state"] == "PAUSED", f"Expected PAUSED, got {paused['state']}"
        revision = self.rpa("read the paused run", "status", run_id)["revision"]

        time.sleep(SCAN_INTERVAL_MS * 8 / 1000)  # Several dispatcher passes over the paused run.
        later = self.rpa("idle dispatcher passes keep the revision", "status", run_id)
        assert later["revision"] == revision, f"Idle dispatcher changed the revision from {revision} to {later['revision']}"

        updated = self.rpa("update data at the revision read", "data", run_id, "--revision", str(revision),
                           "--data", '{"note": "checked"}')
        assert updated["revision"] == revision + 1, "A data update did not advance the revision by one"
        refused = self.rpa("a stale revision is refused", "data", run_id, "--revision", str(revision),
                           "--data", '{"note": "stale"}', expect_failure=True)
        assert "refused the request (409)" in refused, f"Stale update was not reported as a conflict: {refused.strip()}"
        assert self.rpa("the update is stored", "status", run_id)["data"] == {"note": "checked"}

        self.rpa("an invalid token is refused", "status", run_id, token_env="BAOBAB_CHECK_BAD_TOKEN", expect_failure=True)

        resumed = self.rpa("resume the run", "control", run_id, "resume")
        assert resumed["state"] == "READY", f"Expected READY after resume, got {resumed['state']}"
        stopped = self.rpa("stop the run", "control", run_id, "stop")
        assert stopped["state"] == "STOPPED", f"Expected STOPPED, got {stopped['state']}"

        self.runs_belong_to_documents_and_other_runs(descriptor)
        self.bots_are_found_and_started_by_name()
        self.triggers_start_bots_from_documents()
        self.worker_finds_its_work_behind_another_backlog(descriptor)
        self.a_parent_bot_fans_out_to_another_bot()

    def wait_for(self, name: str, check, seconds: float = 20):
        """Polls `check` until it returns something truthy; records the step either way."""
        started = time.monotonic()
        while time.monotonic() - started < seconds:
            found = check()
            if found:
                self.steps.append({"step": name, "command": ["wait"], "exit": 0, "expected_refusal": False, "passed": True,
                                   "seconds": round(time.monotonic() - started, 2), "stdout": "", "stderr": ""})
                return found
            time.sleep(0.3)
        self.steps.append({"step": name, "command": ["wait"], "exit": 1, "expected_refusal": False, "passed": False,
                           "stdout": "", "stderr": ""})
        raise AssertionError(f"{name}: not seen within {seconds}s")

    def register(self, descriptor: dict) -> Path:
        path = self.root / (descriptor["name"] + "-" + descriptor["version"] + ".json")
        path.write_text(json.dumps(descriptor, indent=2), encoding="utf-8")
        self.rpa(f"register {descriptor['name']} {descriptor['version']}", "register", str(path), "--principal", "developer@baobab.local")
        return path

    def comment(self, content: str, comment_type: str = "Comment") -> str:
        return str(self.document_api("POST", "/api/document/Comment", {
            "comment_type": comment_type, "reference_type": "User", "reference_id": "developer@baobab.local",
            "comment_by": "developer@baobab.local", "content": content})["name"])

    def bots_are_found_and_started_by_name(self) -> None:
        self.register({**WORKFLOW, "version": "2", "title": "CLI check", "description": "Checks the command line end to end"})
        found = self.rpa("find bots by part of their description", "bots", "--search", "end to end")
        assert [(bot["name"], bot["version"]) for bot in found] == [("cli-check", "2")], f"Search found {found}"
        run = self.rpa("start a bot by name, which picks its latest version", "start", "cli-check", "--key", "latest-" + str(uuid4()))
        assert run["definition"]["version"] == "2", "Starting by name did not use the latest version"
        self.rpa("stop the latest-version run", "control", run["id"], "stop")

    def triggers_start_bots_from_documents(self) -> None:
        self.register({**WORKFLOW, "name": "comment-follow-up", "documents": ["Comment"], "triggers": [
            {"on": "document", "document": "Comment", "events": ["insert"], "when": {"content": "Please follow up"}}]})
        self.register({**WORKFLOW, "name": "info-sweeper", "documents": ["Comment"], "triggers": [
            {"on": "poll", "document": "Comment", "when": {"comment_type": "Info"}, "everySeconds": 1, "limit": 10}]})
        found = self.rpa("find the bots that work on a document type", "bots", "--document", "Comment")
        assert {"comment-follow-up", "info-sweeper"} <= {bot["name"] for bot in found}, f"Bots for Comment: {found}"

        quiet = self.comment("Nothing to do")
        follow_up = self.comment("Please follow up")
        runs = self.wait_for("saving a matching document starts its bot", lambda: [
            run for run in self.rpa("list runs about the saved document", "list", "--reference", f"Comment/{follow_up}", record=False)
            if run["workflow"] == "comment-follow-up"])
        assert len(runs) == 1, f"Expected one triggered run, got {runs}"
        time.sleep(1)
        assert not self.rpa("a document that does not match starts nothing", "list", "--reference", f"Comment/{quiet}"), \
            "A non-matching document started a bot"

        infos = [self.comment("Sweep me", "Info") for _ in range(2)]
        for info in infos:
            self.wait_for("a polling trigger picks up a matching document", lambda info=info: [
                run for run in self.rpa("list runs about the polled document", "list", "--reference", f"Comment/{info}", record=False)
                if run["workflow"] == "info-sweeper"])

    def a_parent_bot_fans_out_to_another_bot(self) -> None:
        """One bot splits the work and another bot, possibly from another app, handles each part."""
        from baobab_rpa import Client, Worker, Workflow, completed, waiting

        parent = {"name": "fan-out", "version": "1", "start": "split",
                  "nodes": {"split": {"implementation": "split", "outcomes": {"SPLIT_DONE": "done"}}}, "ends": ["done"]}
        child = {"name": "fan-item", "version": "1", "start": "item",
                 "nodes": {"item": {"implementation": "item", "outcomes": {"DONE": "done"}}}, "ends": ["done"]}
        parent_path = self.register(parent)
        self.register(child)
        client = Client(self.host, "default", self.environment["BAOBAB_TOKEN"])

        def split(context):
            kids = [context.start_bot("fan-item", f"{context.run_id}:{n}", {"n": n}) for n in range(3)]  # Idempotent.
            runs = [client.get_run(kid["id"]) for kid in kids]
            if all(run["state"] == "COMPLETED" for run in runs):
                return completed("SPLIT_DONE", {"total": sum(run["outputs"]["item"]["square"] for run in runs)})
            return waiting(event_key="children")

        def item(context):
            return completed("DONE", {"square": context.input["n"] ** 2})

        run_id = self.rpa("start a bot that splits its work", "start", str(parent_path), "--key", "fan-" + str(uuid4()))["id"]
        worker = Worker(client, self.root / "fan-spool", label="Fan-out check worker")
        split_step, item_step = Workflow(parent).implementation("split"), Workflow(child).implementation("item")

        def progress():
            worker.poll(split_step, split)
            worker.poll(item_step, item)
            return client.get_run(run_id)["state"] == "COMPLETED"

        self.wait_for("the parent waits for its children, then completes", progress, seconds=30)
        done = self.rpa("the parent gathered its children's results", "status", run_id)
        assert done["outputs"]["split"] == {"total": 0 + 1 + 4}, f"Unexpected gathered output {done['outputs']}"
        kids = self.rpa("list the parent's children", "list", "--parent", run_id)
        assert len(kids) == 3 and {kid["workflow"] for kid in kids} == {"fan-item"}, f"Children: {kids}"

    def document_api(self, method: str, path: str, body: dict | None = None):
        request = Request(self.host + path, method=method, data=None if body is None else json.dumps(body).encode(), headers={
            "Authorization": "Bearer " + self.environment["BAOBAB_TOKEN"], "X-Baobab-Tenant": "default",
            "Content-Type": "application/json", "X-Baobab-Automation-Protocol": "experimental-1"})
        try:
            with urlopen(request, timeout=30) as response:
                return json.load(response)
        except HTTPError as error:
            raise AssertionError(f"{method} {path} refused ({error.code}): {error.read(2000).decode(errors='replace')}") from None

    def runs_belong_to_documents_and_other_runs(self, descriptor: Path) -> None:
        """Runs record the document they work on and the run that started them; both are searchable."""
        # A core document every installation has; any document the user can edit works the same way.
        page = self.document_api("POST", "/api/document/Comment", {
            "comment_type": "Comment", "reference_type": "User", "reference_id": "developer@baobab.local",
            "comment_by": "developer@baobab.local", "content": "Automation reference check"})
        page_name, page_id = str(page["name"]), str(page["id"])
        self.record = ("Comment", page_name)

        run = self.rpa("start a run about a document", "start", str(descriptor), "--key", "doc-" + str(uuid4()),
                       "--reference", f"Comment/{page_name}")
        assert (run["referenceType"], run["referenceId"]) == ("Comment", page_id), "The run did not record its document by id"
        listed = self.rpa("list runs about that document", "list", "--reference", f"Comment/{page_name}")
        assert [item["id"] for item in listed] == [run["id"]], "Listing by document did not return exactly that run"
        refused = self.rpa("a missing document is refused", "start", str(descriptor), "--key", "doc-" + str(uuid4()),
                           "--reference", "Comment/not-a-comment", expect_failure=True)
        assert "(404)" in refused, f"A missing document was not reported as not found: {refused.strip()}"

        documents = self.document_api("GET", f"/api/document/AutomationRun?reference_type=Comment&reference_id={page_id}")
        assert [document["name"] for document in documents] == [run["id"]], "The run is not visible through the document API"
        self.steps.append({"step": "the run is an Automation Run document, found by its document", "command": ["GET /api/document/AutomationRun"],
                           "exit": 0, "expected_refusal": False, "passed": True, "stdout": "", "stderr": ""})

        child = self.rpa("start a child run", "start", str(descriptor), "--key", "child-" + str(uuid4()), "--parent", run["id"])
        assert (child["parentRun"], child["rootRun"]) == (run["id"], run["id"]), "The child run did not record its parent and root"
        children = self.rpa("list the parent's child runs", "list", "--parent", run["id"])
        assert [item["id"] for item in children] == [child["id"]], "Listing by parent did not return the child run"
        for item in (run, child):
            self.rpa("stop the document runs", "control", item["id"], "stop")

        # What Desk's "Add external bot" sends: the rpa.json descriptor itself.
        desk_bot = {**WORKFLOW, "name": "desk-bot"}
        self.document_api("POST", "/api/automation/external/descriptors",
                          {"descriptor": desk_bot, "principal": "developer@baobab.local", "runtime": "python"})
        bots = self.document_api("GET", "/api/document/AutomationBot?runtime=python")
        published = [bot for bot in bots if bot["name"] == "desk-bot@1"]
        assert published and published[0]["steps"] == 1, "The bot published from a descriptor is not an Automation Bot"
        self.steps.append({"step": "a bot published from its descriptor, as Desk does, is an Automation Bot document",
                           "command": ["POST /api/automation/external/descriptors"], "exit": 0, "expected_refusal": False,
                           "passed": True, "stdout": "", "stderr": ""})

    def worker_finds_its_work_behind_another_backlog(self, descriptor: Path) -> None:
        """A bot built with the Python SDK, as an outside worker would be, claims and completes a run through the server."""
        sys.path.insert(0, str(self.workspace.root / "sdk" / "python" / "rpa" / "src"))
        from baobab_rpa import Client, Worker, Workflow, completed

        client = Client(self.host, "default", self.environment["BAOBAB_TOKEN"])
        backlog = self.root / "backlog.json"
        backlog.write_text(json.dumps(BACKLOG, indent=2), encoding="utf-8")
        self.rpa("register a second bot that has no worker", "register", str(backlog), "--principal", "developer@baobab.local")
        for item in range(BACKLOG_RUNS):  # Setup data, not the behaviour under test.
            client.start(BACKLOG["name"], BACKLOG["version"], f"backlog-{item}", {"item": item})

        run_id = self.rpa("start a run behind the backlog", "start", str(descriptor), "--key", "worker-" + str(uuid4()))["id"]
        worker = Worker(client, self.root / "worker-spool", label="CLI check worker")
        implementation = Workflow(WORKFLOW).implementation("review")
        started = time.monotonic()
        handled = None
        while handled is None and time.monotonic() - started < CLAIM_SECONDS:
            handled = worker.poll(implementation, lambda context: completed("DONE", {"checked": True, "run": context.run_id}))
            if handled is None:
                time.sleep(0.2)
        elapsed = round(time.monotonic() - started, 2)
        self.steps.append({"step": f"a worker claims its run past {BACKLOG_RUNS} queued runs of another bot", "command": ["python sdk worker"],
                           "exit": 0 if handled else 1, "expected_refusal": False, "passed": bool(handled), "seconds": elapsed,
                           "stdout": "", "stderr": ""})
        assert handled, f"The worker found no work within {CLAIM_SECONDS}s behind {BACKLOG_RUNS} queued runs"
        done = self.rpa("the worker's run completed", "status", run_id)
        assert done["state"] == "COMPLETED", f"Expected COMPLETED, got {done['state']}: {done.get('reason')}"
        assert done["outputs"]["review"] == {"checked": True, "run": run_id}, "The worker's output was not stored"
        assert len(done["attempts"]) == 1, "The run was attempted more than once"


def run_automation_test(workspace: Workspace, *, build: bool, timeout: int, database: str = "h2", desk: bool = False,
                        live: bool = False, gui: bool = False) -> Path:
    if database not in {"h2", "postgres"}:
        raise ValueError("Database must be h2 or postgres; external databases are not accepted")
    if build:
        from baobab_cli.services.local_runtime import load_state
        if load_state(workspace, "engine") or load_state(workspace, "desk"):
            raise ValueError("Stop the local stack before rebuilding, or use --no-build")
        print("Building and verifying the backend...", flush=True)
        build_modules(workspace, ["baobab-server"])
    with socket.socket() as listener:
        listener.bind(("127.0.0.1", 0))
        port = listener.getsockname()[1]
    run_id = str(uuid4())
    root, settings = isolated_settings(workspace, run_id, port)
    root.mkdir(parents=True, exist_ok=False)
    settings.update({"baobab.automation.enabled": "true",
                     "baobab.automation.scan-interval-ms": str(SCAN_INTERVAL_MS)})
    host = f"http://127.0.0.1:{port}"
    report = {"run_id": run_id, "kind": "automation", "host": host, "database": database, "status": "starting"}
    process = None
    check = None
    postgres = OwnedPostgres(run_id, root) if database == "postgres" else None
    try:
        extra = {}
        if postgres is not None:
            settings.update(postgres.start())
            extra["BAOBAB_TEST_DB_PASSWORD"] = postgres.password
            report["postgres"] = postgres.details
        process = launch_isolated_server(workspace, root, settings, workspace_java_args(workspace.root), extra)
        print(f"Starting an isolated {database} automation test server. Results: {root}", flush=True)
        await_isolated_server(process, host, run_id, root, timeout)
        check = Check(workspace, root, host, prepare_calls(host)["default"])
        check.environment["BAOBAB_CHECK_BAD_TOKEN"] = "not-a-valid-token"
        check.scenario()
        if live:
            from baobab_cli.services.automation_live import run_live
            run_live(check)
        if gui:
            from baobab_cli.services.automation_live import run_gui
            run_gui(check)
        if desk:
            from baobab_cli.services.desk_check import check_desk
            check.steps.extend(check_desk(workspace.root, host, root, record=check.record, bot=WORKFLOW["name"]))
        report["status"] = "passed"
        return root
    except AssertionError as failure:
        report.update(status="failed", error=str(failure))
        raise ValueError(f"Automation check failed: {failure}. Inspect {root}") from None
    except BaseException as error:
        report.update(status="failed", error=str(error))
        raise
    finally:
        try:
            try:
                if process is not None:
                    stop_owned_process(process)
            finally:
                if postgres is not None:
                    postgres.stop()
        finally:
            report["steps"] = check.steps if check else []
            report["server_stopped"] = process is None or process.poll() is not None
            (root / "automation-check.json").write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
            for step in report["steps"]:
                print(f"  {'ok  ' if step['passed'] else 'FAIL'} {step['step']}", flush=True)
