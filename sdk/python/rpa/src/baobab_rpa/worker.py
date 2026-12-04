from __future__ import annotations

import json
import os
import tempfile
import uuid
import time
import traceback
import mimetypes
import copy
from .errors import AutomationError, ControlRequested
from pathlib import Path
from urllib.parse import quote, urlencode, urlparse
from urllib.request import Request, build_opener, HTTPRedirectHandler
from urllib.error import HTTPError


class _NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, request, fp, code, message, headers, new_url):
        return None


def completed(code, output=None):
    return _result("completed", code, output or {}, effect="confirmed")


def waiting(*, event_key=None, wake_at=None):
    if (event_key is None) == (wake_at is None):
        raise ValueError("Provide exactly one event key or timer")
    return _result("waiting", None, {}, eventKey=event_key, wakeAt=wake_at, effect="none")


def failed(code, *, effect="unknown"):
    return _result("failed", code, {}, effect=effect)


def _result(status, code, output, **kwargs):
    result = dict(status=status, code=code, output=output, checkpoint={}, eventKey=None, wakeAt=None)
    result.update(kwargs)
    return result


class Client:
    def __init__(self, base_url, tenant, token, *, timeout=30):
        address = urlparse(base_url)
        if address.scheme != "https" and not (address.scheme == "http" and address.hostname in {"127.0.0.1", "localhost", "::1"}):
            raise ValueError("Use HTTPS, or loopback HTTP for testing")
        if address.username or address.password or address.query or address.fragment:
            raise ValueError("Invalid manager address")
        self.base_url, self.tenant, self.token, self.timeout = base_url.rstrip("/"), tenant, token, timeout

    def request(self, path, body=None):
        if not path.startswith("/api/automation/") or ".." in path or "\\" in path:
            raise ValueError("Use a local automation API path")
        return self._send(path, None if body is None else json.dumps(body, allow_nan=False).encode())

    def _send(self, path, data=None, *, method=None, content_type="application/json"):
        if not path.startswith(("/api/automation/", "/api/document/", "/api/core/files/upload")) or ".." in path or "\\" in path or "#" in path:
            raise ValueError("Use a supported local Baobab API path")
        request = Request(self.base_url + path, data=data, method=method, headers={
            "Authorization": "Bearer " + self.token,
            "X-Baobab-Tenant": self.tenant,
            "X-Baobab-Automation-Protocol": "experimental-1",
            "Content-Type": content_type,
        })
        with build_opener(_NoRedirect).open(request, timeout=self.timeout) as response:
            data = response.read(1_048_577)
            if len(data) > 1_048_576:
                raise ValueError("Manager response exceeds 1 MiB")
            return json.loads(data) if data else None

    def list_documents(self, document_type, *, limit=50, **equals):
        """Documents matching every field given, with your permissions and record scopes."""
        query = urlencode(dict(equals, limit=limit))
        return self._send("/api/document/" + quote(document_type, safe="") + "?" + query)

    def get_document(self, document_type, name):
        return self._send("/api/document/" + quote(document_type, safe="") + "/" + quote(name, safe=""))

    def start(self, workflow, version, business_key, inputs=None, *, reference=None, parent_run=None):
        """Start a run of a bot; ``version`` may be None for its latest. ``reference`` is ``(document_type, name)`` of a document you may write; ``parent_run``
        links a sub-process or batch item to the run that started it. The same business key returns the same run."""
        body = dict(workflow=workflow, version=version, instanceKey=business_key, input=inputs or {})
        if reference is not None:
            body["referenceType"], body["reference"] = reference
        if parent_run is not None:
            body["parentRun"] = parent_run
        return self.request("/api/automation/runs", body)

    def bots(self, *, search=None, document=None):
        """Bots this account can see, native or external: any part of the name, title, description or owning
        app matching ``search``, and working on ``document`` when given."""
        query = {key: value for key, value in (("search", search), ("document", document)) if value}
        return self.request("/api/automation/bots" + ("?" + urlencode(query) if query else ""))

    def runs(self, *, reference=None, parent_run=None, state=None, workflow=None, limit=50, offset=0):
        """Runs newest first, optionally about one document, under one parent run, in one state or of one bot."""
        query = dict(limit=limit, offset=offset)
        if reference is not None:
            query["referenceType"], query["reference"] = reference
        for key, value in (("parentRun", parent_run), ("state", state), ("workflow", workflow)):
            if value is not None:
                query[key] = value
        return self.request("/api/automation/runs?" + urlencode(query))

    def get_run(self, run_id):
        return self.request("/api/automation/runs/" + quote(run_id, safe=""))

    def run_url(self, run_id):
        return self.base_url + "/desk/automation?run=" + quote(run_id, safe="")

    def status(self, run_id):
        run = self.get_run(run_id)
        url = run.get("checkpoint", {}).get("url")
        if not url:
            for output in run.get("outputs", {}).values():
                if output.get("url"): url = output["url"]
        return dict(id=run["id"], state=run["state"], step=run["node"], current_url=url,
                    management_url=self.run_url(run_id), checkpoint=run.get("checkpoint", {}),
                    data=run.get("data", {}), input=run.get("input", {}), outputs=run.get("outputs", {}),
                    revision=run["revision"])

    def reconcile(self, run_id, evidence, *, outcome=None, output=None):
        """Settle a run whose effect was uncertain. With ``outcome``, the effect happened and the run continues as
        if the step had reported it; without, the step changed nothing and may run again. Evidence is required."""
        result = None if outcome is None else dict(status="completed", code=outcome, output=output or {}, effect="confirmed", checkpoint={})
        return self.request("/api/automation/runs/" + quote(run_id, safe="") + "/reconcile",
                            dict(effectConfirmed=outcome is not None, evidence=evidence, result=result))

    def control(self, run_id, control):
        if control not in {"RUN", "PAUSE", "STOP"}: raise ValueError("Unknown control")
        return self.request("/api/automation/runs/" + quote(run_id, safe="") + "/control/" + control, {})

    def pause(self, run_id): return self.control(run_id, "PAUSE")
    def resume(self, run_id): return self.control(run_id, "RUN")
    def stop(self, run_id): return self.control(run_id, "STOP")

    def update_data(self, run_id, expected_revision, data):
        return self.request("/api/automation/runs/" + quote(run_id, safe="") + "/data",
                            dict(expectedRevision=expected_revision, data=data))

    def register(self, workflow, principal, *, runtime="python"):
        """Operator-approved enrollment; a worker token alone never grants publication rights."""
        return self.request("/api/automation/external/workflows", dict(definition=workflow.definition(),
                            principal=principal, runtime=runtime))

    def save_document(self, document_type, values, *, name=None):
        """Normal lifecycle and permissions apply; pass the read version on updates."""
        path = "/api/document/" + quote(document_type, safe="")
        if name is not None:
            path += "/" + quote(name, safe="")
        return self._send(path, json.dumps(values, allow_nan=False).encode(), method="POST" if name is None else "PUT")

    def upload_file(self, file_path, *, document_type="File", document_id=None, folder_path=None):
        path = Path(file_path)
        with path.open("rb") as stream:
            content = stream.read(8_388_609)
        if len(content) > 8_388_608:
            raise ValueError("SDK file upload exceeds 8 MiB")
        filename = path.name.replace('"', '_').replace("\r", '_').replace("\n", '_')
        boundary = "baobab-" + uuid.uuid4().hex
        fields = {"documentType": document_type, "isPrivate": "true"}
        if document_id is not None: fields["documentId"] = document_id
        if folder_path is not None: fields["folderPath"] = folder_path
        parts = [f'--{boundary}\r\nContent-Disposition: form-data; name="{key}"\r\n\r\n{value}\r\n'.encode()
                 for key, value in fields.items()]
        content_type = mimetypes.guess_type(filename)[0] or "application/octet-stream"
        parts.append(f'--{boundary}\r\nContent-Disposition: form-data; name="file"; filename="{filename}"\r\nContent-Type: {content_type}\r\n\r\n'.encode() + content + b"\r\n")
        parts.append(f'--{boundary}--\r\n'.encode())
        return self._send("/api/core/files/upload", b"".join(parts), content_type="multipart/form-data; boundary=" + boundary)

    def announce(self, incarnation, label, implementations):
        self._presence = (incarnation, label, sorted(implementations))
        self._presence_at = float('-inf')
        return self.keepalive()

    def keepalive(self):
        if getattr(self, '_presence_disabled', False): return None
        if hasattr(self, "_presence") and time.monotonic() - self._presence_at >= 30:
            incarnation, label, implementations = self._presence
            try:
                receipt = self.request("/api/automation/workers/heartbeat", dict(incarnation=incarnation, label=label, implementations=implementations))
            except HTTPError as error:
                if error.code != 404: raise
                self._presence_disabled = True  # Older experimental managers can still execute work.
                return None
            self._presence_at = time.monotonic()
            return receipt


class Context:
    def __init__(self, client, run_id, claim):
        self.client, self.run_id, self.assignment = client, run_id, claim["assignment"]
        self.input, self.checkpoint = copy.deepcopy(claim["input"]), copy.deepcopy(claim["checkpoint"])
        self.outputs = copy.deepcopy(claim.get("outputs", {}))
        self.data = copy.deepcopy(claim.get("data", {}))
        self.metadata = copy.deepcopy(claim.get("metadata", {}))
        self.operation_key = self.assignment["operationKey"]
        self.sequence = 0

    def save_checkpoint(self, checkpoint):
        self.sequence += 1
        message = dict(assignmentId=self.assignment["id"], incarnation=self.assignment["incarnation"],
                       messageId=str(uuid.uuid4()), sequence=self.sequence, checkpoint=checkpoint)
        receipt = self.client.request(self._path("checkpoint"), message)
        self.checkpoint = checkpoint
        return receipt

    def start_bot(self, bot, key, inputs=None, *, version=None, reference=None, linked=True):
        """Start another bot, which may live in another app or outside Baobab; ``version`` None means its latest.

        The key is the new run's business key: starting it again returns the same run, so a retried step never
        doubles the work. A linked run records this run as its parent: return ``waiting(event_key="children")``
        to resume when every linked run has finished, or wait for ``"child:<run id>"`` for one of them. Pass
        ``linked=False`` to start a bot that carries on independently."""
        return self.client.start(bot, version, key, inputs, reference=reference, parent_run=self.run_id if linked else None)

    def children(self, *, state=None):
        """Linked runs this run started, newest first; read each with ``client.get_run`` for its outputs."""
        return self.client.runs(parent_run=self.run_id, state=state, limit=200)

    def check_control(self):
        if hasattr(self.client, "keepalive"): self.client.keepalive()
        receipt = self.client.request(self._path("heartbeat"), dict(
            assignmentId=self.assignment["id"], incarnation=self.assignment["incarnation"], leaseSeconds=300))
        if receipt["control"] != "RUN":
            raise ControlRequested(receipt["control"])

    def register_file(self, file_id, title, *, message_id=None):
        return self.client.request(self._path("artifacts"), dict(assignmentId=self.assignment["id"],
            incarnation=self.assignment["incarnation"], messageId=message_id or str(uuid.uuid4()), title=title, fileId=file_id))

    def attach_file(self, file_path, title, *, document_type="File", document_id=None):
        media = self.client.upload_file(file_path, document_type=document_type, document_id=document_id,
                                        folder_path="Automation/" + self.run_id)
        return self.register_file(media["fileId"], title)

    def log_exception(self, title, error=None, *, message=None, message_id=None):
        return self.client.request(self._path("exceptions"), dict(assignmentId=self.assignment["id"],
            incarnation=self.assignment["incarnation"], messageId=message_id or str(uuid.uuid4()), title=title,
            message=(message or (str(error) if error else ""))[:4000],
            exceptionClass=type(error).__name__ if error else None,
            stackTrace="".join(traceback.format_exception(error))[:32000] if error else None))

    def _path(self, action):
        return "/api/automation/runs/" + quote(self.run_id, safe="") + "/" + action


class Worker:
    def __init__(self, client, spool_directory, *, resource_providers=None, environment=(), label="Python worker", implementations=()):
        self.client = client
        self.incarnation = str(uuid.uuid4())
        self.spool = Path(spool_directory)
        self.spool.mkdir(parents=True, exist_ok=True, mode=0o700)
        if isinstance(client, Client):
            scope = client.base_url + "\n" + client.tenant
            marker = self.spool / ".scope"
            try:
                descriptor = os.open(marker, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
            except FileExistsError:
                if marker.read_text(encoding="utf-8") != scope:
                    raise AutomationError("FOREIGN_SPOOL", "Use a separate receipt spool per manager and tenant", effect="none")
            else:
                with os.fdopen(descriptor, "w", encoding="utf-8") as stream: stream.write(scope)
        self.providers, self.sessions = resource_providers or {}, {}
        self.environment = list(environment)
        self.label, self.implementations = label, set(implementations)

    def poll(self, implementation, handler):
        changed = implementation not in self.implementations
        self.implementations.add(implementation)
        if hasattr(self.client, "announce"):
            if changed or not hasattr(self.client, "_presence"):
                self.client.announce(self.incarnation, self.label, self.implementations)
            else:
                self.client.keepalive()
        if list(self.spool.glob("*.json")):
            raise RuntimeError("Deliver pending results before claiming more work")
        claim = self.client.request("/api/automation/claims", dict(implementation=implementation,
            incarnation=self.incarnation, leaseSeconds=300, environment=self.environment))
        if not claim:
            return None
        return self._execute_claim(claim["runId"], claim, handler)

    def execute(self, run_id, implementation, handler):
        # An unacknowledged result is replayed, never the handler that produced it.
        pending = list(self.spool.glob("*.json"))
        if pending:
            raise RuntimeError("Deliver pending results before claiming more work")
        claim = self.client.request("/api/automation/runs/" + quote(run_id, safe="") + "/claim", dict(
            implementation=implementation, incarnation=self.incarnation, leaseSeconds=300, environment=self.environment))
        return self._execute_claim(run_id, claim, handler)

    def _execute_claim(self, run_id, claim, handler):
        context = Context(self.client, run_id, claim)
        resource_key = claim.get("resource")
        provider_key = claim.get("resourceProvider") or resource_key
        try:
            context.check_control()
            context.resource = None
            if resource_key:
                provider = self.providers[provider_key]
                if run_id not in self.sessions:
                    self.sessions[run_id] = provider.acquire_for(context) if hasattr(provider, "acquire_for") else provider.acquire()
                context.resource = self.sessions[run_id]
                provider.ensure_valid(context.resource)
            result = handler(context)
        except AutomationError as failure:
            result = failed(failure.code, effect=failure.effect)
            if failure.effect == "unknown": self._report_failure(context, failure)
        except Exception as failure:
            # Arbitrary bot code may already have acted on the target.
            result = failed("HANDLER_EXCEPTION", effect="unknown")
            self._report_failure(context, failure)
        message = dict(assignmentId=claim["assignment"]["id"], incarnation=self.incarnation,
                       messageId=str(uuid.uuid4()), result=result)
        envelope = dict(path=context._path("result"), body=message, resource=resource_key, provider=provider_key, runId=run_id,
                        releasePath=context._path("release"))
        destination = self.spool / (message["messageId"] + ".json")
        self._persist(destination, envelope)
        return self._deliver(destination)

    def _report_failure(self, context, failure):
        if not isinstance(self.client, Client): return
        try: context.log_exception("Python automation step failed", failure)
        except Exception: pass  # Diagnostics are best-effort; the result spool remains authoritative.

    def _persist(self, destination, envelope):
        descriptor, name = tempfile.mkstemp(prefix="pending-", suffix=".tmp", dir=self.spool)
        with os.fdopen(descriptor, "w", encoding="utf-8") as stream:
            json.dump(envelope, stream, allow_nan=False)
            stream.flush()
            os.fsync(stream.fileno())
        os.replace(name, destination)

    def _deliver(self, path):
        envelope = json.loads(path.read_text(encoding="utf-8"))
        receipt = self.client.request(envelope["path"], envelope["body"])
        if receipt.get("cleanupRequired") and envelope.get("resource") and "release" not in envelope:
            cleaned = False
            try:
                session = self.sessions.pop(envelope["runId"], None)
                if session is not None:
                    self.providers[envelope.get("provider") or envelope["resource"]].release(session)
                    cleaned = True
            except Exception:
                pass
            envelope["release"] = dict(assignmentId=envelope["body"]["assignmentId"],
                                       incarnation=envelope["body"]["incarnation"], cleaned=cleaned)
            self._persist(path, envelope)
        if "release" in envelope:
            receipt = self.client.request(envelope["releasePath"], envelope["release"])
        path.unlink()
        return receipt

    def deliver_pending(self):
        return [self._deliver(path) for path in sorted(self.spool.glob("*.json"))]
