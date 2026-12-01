"""Opt-in standalone execution with local durable snapshots, never an implicit manager connection."""
import copy
import json
import os
from pathlib import Path
import tempfile
import uuid
import threading
import hashlib
from .locks import FileLease
from datetime import datetime, timezone
from .errors import AutomationError, ControlRequested, ValidationError
from .worker import failed


class LocalContext:
    def __init__(self, runner):
        self.runner, self.run_id = runner, runner.state["id"]
        self.input = copy.deepcopy(runner.state["input"])
        self.checkpoint = copy.deepcopy(runner.state["checkpoint"])
        self.outputs = copy.deepcopy(runner.state["outputs"])
        self.data = copy.deepcopy(runner.state["data"])
        self.metadata = dict(runId=self.run_id, mode="standalone")
        self.operation_key = f'{self.run_id}:{runner.state["node"]}:{runner.state["visit"]}'
        self.resource = None

    def check_control(self):
        if self.runner.state["control"] != "RUN": raise ControlRequested(self.runner.state["control"])

    def save_checkpoint(self, checkpoint):
        self.runner.state["checkpoint"] = copy.deepcopy(checkpoint)
        self.checkpoint = copy.deepcopy(checkpoint)
        self.runner.persist()

    def attach_file(self, file_path, title, **_):
        reference = dict(kind="local_file", title=title, reference=Path(file_path).resolve().as_uri())
        self.runner.state["evidence"].append(reference)
        self.runner.persist()
        return reference

    def log_exception(self, title, error=None, *, message=None, **_):
        reference = dict(kind="local_exception", title=title, message=message or str(error or ""))
        self.runner.state["evidence"].append(reference)
        self.runner.persist()
        return reference


class LocalRunner:
    def __init__(self, workflow, handlers, directory, *, inputs=None, run_id=None, providers=None, resource_directory=None):
        self.workflow, self.handlers, self.providers = workflow, handlers, providers or {}
        self.directory = Path(directory)
        self.directory.mkdir(parents=True, exist_ok=True, mode=0o700)
        run_id = run_id or str(uuid.uuid4())
        if str(uuid.UUID(run_id)) != run_id: raise ValidationError("INVALID_RUN_ID", "Use a canonical run UUID")
        self.path = self.directory / (run_id + ".json")
        self.session, self.resource_key = None, None
        self.account_key, self._resource_lease = None, None
        self.resource_directory=Path(resource_directory) if resource_directory else self.directory/".resources"
        self._mutex = threading.RLock()
        self._lock_file = FileLease(self.path.with_suffix(".lock"))
        if self.path.exists():
            self.state = json.loads(self.path.read_text(encoding="utf-8"))
            if self.state["definition"] != workflow.definition():
                self._lock_file.close()
                raise ValidationError("IMMUTABLE_DEFINITION", "Resume requires the original configured workflow version")
            if self.state["state"] == "RUNNING" or self.state.get("resourceOpen"):
                self.state["state"], self.state["reason"] = "RECONCILING", "PROCESS_LOST_DURING_STEP"
                self.persist()
        else:
            self.state = dict(id=run_id, definition=workflow.definition(), input=copy.deepcopy(inputs or {}),
                outputs={}, checkpoint={}, data={}, evidence=[], node=workflow.descriptor["start"], visit=1,
                state="READY", control="RUN", wakeAt=None, waitKey=None)
            self.persist()

    def persist(self):
        descriptor, temporary = tempfile.mkstemp(prefix="snapshot-", suffix=".tmp", dir=self.directory)
        try:
            with os.fdopen(descriptor, "w", encoding="utf-8") as stream:
                json.dump(self.state, stream, allow_nan=False)
                stream.flush()
                os.fsync(stream.fileno())
            os.replace(temporary, self.path)
        finally:
            if os.path.exists(temporary): os.unlink(temporary)

    def _release_resource(self):
        if self.session is not None:
            cleaned = False
            try:
                self.providers[self.resource_key].release(self.session)
                cleaned = True
                marker=self.resource_directory/(hashlib.sha256(self.account_key.encode()).hexdigest()+".quarantine")
                marker.unlink(missing_ok=True)
            except Exception:
                self.state["state"], self.state["reason"] = "RECONCILING", "CLEANUP_UNCONFIRMED"
                marker=self.resource_directory/(hashlib.sha256(self.account_key.encode()).hexdigest()+".quarantine")
                marker.write_text(self.state["id"],encoding="utf-8")
                self.persist()
                raise
            finally:
                self.session = None
                self.resource_key = None
                self.state["resourceOpen"] = not cleaned
                self.account_key = None
                if self._resource_lease:
                    self._resource_lease.close()
                    self._resource_lease = None

    def close(self):
        if self._lock_file.closed: return
        try:
            retained = self.session is not None
            self._release_resource()
            if retained and self.state["state"] == "READY":
                self.state["state"], self.state["reason"] = "RECONCILING", "SESSION_CLOSED_BETWEEN_VISITS"
            self.persist()
        finally:
            self._lock_file.close()

    def control(self, action):
        if action not in {"RUN", "PAUSE", "STOP"}: raise ValidationError("INVALID_CONTROL", "Use RUN, PAUSE or STOP")
        with self._mutex:
            if self.state["state"] in {"COMPLETED", "STOPPED"}:
                raise ValidationError("TERMINAL_RUN", "Start a new run for another execution")
            self.state["control"] = action
            if self.state["state"] != "RECONCILING":
                if action == "RUN" and self.state["state"] == "PAUSED":
                    self.state["state"] = self.state.pop("resumeState", "READY")
                elif action != "RUN":
                    self._release_resource()
                    self.state["resumeState"] = self.state["state"]
                    self.state["state"] = "PAUSED" if action == "PAUSE" else "STOPPED"
            self.persist()
            return copy.deepcopy(self.state)

    def retry(self, evidence):
        if not evidence or self.state["state"]!="BLOCKED" or self.state.get("resourceOpen"):
            raise ValidationError("REPAIR_REQUIRED","Only a safely blocked run can be retried with repair evidence")
        self.state.update(state="READY",control="RUN",repairEvidence=evidence)
        self.persist()

    def confirm_cleanup(self, account_key, evidence):
        if not evidence: raise ValidationError("EVIDENCE_REQUIRED","Verify external cleanup before clearing account quarantine")
        marker=self.resource_directory/(hashlib.sha256(account_key.encode()).hexdigest()+".quarantine")
        if self.session is not None or (marker.exists() and marker.read_text(encoding="utf-8") != self.state["id"]):
            raise ValidationError("RESOURCE_OWNERSHIP","Only the owning run can confirm cleanup after its session is closed")
        self.state["cleanupEvidence"]=evidence
        if self.state.get("accountKey") == account_key: self.state["resourceOpen"]=False
        self.persist()
        marker.unlink(missing_ok=True)

    def tick(self):
        with self._mutex:
            if self._lock_file.closed: raise ValidationError("RUNNER_CLOSED", "Open a new runner to resume this run")
            return self._tick()

    def _tick(self):
        if self.state["state"] in {"COMPLETED", "STOPPED", "PAUSED", "RECONCILING", "BLOCKED"}:
            return copy.deepcopy(self.state)
        if self.state["state"] == "WAITING":
            if not self.state["wakeAt"] or datetime.fromisoformat(self.state["wakeAt"].replace("Z", "+00:00")) > datetime.now(timezone.utc):
                return copy.deepcopy(self.state)
        if self.state["control"] != "RUN":
            self._release_resource()
            self.state["state"] = "PAUSED" if self.state["control"] == "PAUSE" else "STOPPED"
            self.persist()
            return copy.deepcopy(self.state)
        node = self.workflow.descriptor["nodes"][self.state["node"]]
        context = LocalContext(self)
        self.state["state"] = "RUNNING"
        self.persist()  # A lost process after this point is uncertain, never an automatic replay.
        try:
            key = node.get("resource")
            account_key=self.workflow.resource_key(node,self.state["input"])
            if key != self.resource_key or account_key != self.account_key:
                self._release_resource()
            if key:
                provider = self.providers[key]
                if self.session is None:
                    lease=FileLease(self.resource_directory/(hashlib.sha256(account_key.encode()).hexdigest()+".lock"),"RESOURCE_BUSY")
                    marker=self.resource_directory/(hashlib.sha256(account_key.encode()).hexdigest()+".quarantine")
                    try:
                        if marker.exists():
                            raise ValidationError("RESOURCE_QUARANTINED","External cleanup must be verified before account reuse")
                        # Write intent before launching: a killed process cannot prove the target session closed.
                        marker.write_text(self.state["id"],encoding="utf-8")
                        self.state.update(resourceOpen=True,accountKey=account_key)
                        self.persist()
                        self.session = provider.acquire_for(context) if hasattr(provider, "acquire_for") else provider.acquire()
                    except AutomationError as error:
                        if error.effect == "none" and marker.exists() and marker.read_text(encoding="utf-8") == self.state["id"]:
                            marker.unlink()
                            self.state["resourceOpen"]=False
                        lease.close()
                        raise
                    except Exception:
                        lease.close()
                        raise
                    self._resource_lease, self.account_key=lease, account_key
                    self.resource_key = key
                    self.state["resourceOpen"] = True
                    self.persist()
                context.resource = self.session
                provider.ensure_valid(self.session)
            result = self.handlers[node["implementation"]](context)
        except AutomationError as error:
            result = failed(error.code, effect=error.effect)
        except Exception:
            result = failed("HANDLER_EXCEPTION", effect="unknown")
        if result["effect"] == "unknown":
            self.state["state"], self.state["reason"] = "RECONCILING", result.get("code")
        elif result["status"] == "completed":
            destination = node["outcomes"].get(result["code"])
            if not destination:
                self.state["state"], self.state["reason"] = "RECONCILING", "OUTPUT_CONTRACT_INVALID"
            else:
                self.state["outputs"][self.state["node"]] = copy.deepcopy(result["output"])
                self.state["node"], self.state["visit"], self.state["checkpoint"] = destination, self.state["visit"] + 1, {}
                self.state["state"] = "COMPLETED" if destination in self.workflow.descriptor["ends"] else "READY"
        elif result["status"] == "waiting":
            self.state.update(state="WAITING", wakeAt=result["wakeAt"], waitKey=result["eventKey"])
        else:
            self.state["state"], self.state["reason"] = "BLOCKED", result.get("code")
        next_resource = None if self.state["state"] != "READY" else self.workflow.descriptor["nodes"][self.state["node"]].get("resource")
        next_account = None if self.state["state"] != "READY" else self.workflow.resource_key(self.workflow.descriptor["nodes"][self.state["node"]],self.state["input"])
        if next_resource != self.resource_key or next_account != self.account_key or self.state["state"] != "READY": self._release_resource()
        self.persist()
        return copy.deepcopy(self.state)
