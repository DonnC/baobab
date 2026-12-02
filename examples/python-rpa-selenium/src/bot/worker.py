"""Long-lived worker; each claimed step stays bounded and cooperatively controlled."""
import logging
import argparse
import json
import os
import time
from pathlib import Path
from urllib.error import HTTPError, URLError
from baobab_rpa import Client, Worker, Workflow, LocalRunner, AutomationError
from .browser import BrowserProvider
from . import steps, task_follow_up

# The optional Task follow-up bot; register task-follow-up.json to let this worker serve it too.
FOLLOW_UP = Path(__file__).resolve().parents[2] / "task-follow-up.json"

LOG = logging.getLogger("browser-demo")


def managed(workflow, artifacts):
    handlers = {workflow.implementation(name): getattr(steps, name) for name in steps.IMPLEMENTATIONS}
    if FOLLOW_UP.is_file():
        follow_up = Workflow.load(FOLLOW_UP)
        handlers.update({follow_up.implementation(name): getattr(task_follow_up, name) for name in task_follow_up.IMPLEMENTATIONS})
    worker = Worker(Client(os.environ["BAOBAB_MANAGER_URL"], os.environ["BAOBAB_TENANT"],
                           os.environ["BAOBAB_TOKEN"]), os.environ["BAOBAB_RESULT_SPOOL"],
                    resource_providers={"browser-demo-public-site": BrowserProvider(artifacts)},
                    label="Browser Demo / Selenium", implementations=set(handlers))
    LOG.info("Ready: %s / %s, public test site %s", workflow.name, workflow.version, steps.TARGET)
    while True:
        try:
            worker.deliver_pending()
            active = False
            for implementation, handler in handlers.items():
                if worker.poll(implementation, handler):
                    active = True
            if not active:
                time.sleep(1)
        except HTTPError as error:
            if error.code in (401, 403):
                raise AutomationError("AUTHENTICATION_REQUIRED", "Worker token expired or grant denied; authenticate again") from error
            LOG.exception("Manager request failed; pending receipts remain durable")
            time.sleep(2)
        except (URLError, OSError):
            LOG.exception("Manager unavailable; retry receipts, not effects")
            time.sleep(2)


def main(argv=None):
    parser = argparse.ArgumentParser(description="Standalone Selenium bot; opt into Baobab management")
    parser.add_argument("--managed", action="store_true")
    parser.add_argument("--config", type=Path, default=Path(__file__).resolve().parents[2] / "rpa.json")
    parser.add_argument("--resume", help="Standalone run UUID to reopen from its durable snapshot")
    parser.add_argument("--input", default='{"reviewSeconds":5,"simulateUncertain":false}')
    args = parser.parse_args(argv)
    config = args.config if args.config.is_file() else Path(__file__).with_name("rpa.json")
    workflow = Workflow.load(config)
    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(message)s")
    artifacts = os.environ.setdefault("BAOBAB_BOT_ARTIFACTS", str(Path.cwd() / ".demo/artifacts"))
    if args.managed:
        return managed(workflow, artifacts)
    runner = LocalRunner(workflow, {name: getattr(steps, name) for name in steps.IMPLEMENTATIONS},
        Path.cwd() / ".demo/runs", inputs=json.loads(args.input), run_id=args.resume,
        providers={"browser-demo-public-site": BrowserProvider(artifacts)})
    LOG.info("Standalone run %s; no Baobab connection", runner.state["id"])
    try:
        while True:
            state = runner.tick()
            if state["state"] not in {"READY", "WAITING"}:
                LOG.info("Run %s: %s", state["id"], state["state"])
                return 0 if state["state"] == "COMPLETED" else 2
            time.sleep(1)
    finally:
        runner.close()
