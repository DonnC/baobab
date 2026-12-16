"""Real HTTP checks across replicas using the runner's disposable PostgreSQL database."""
import json
import base64
import os
import socket
import subprocess
import time
from urllib.request import Request, urlopen
from urllib.error import HTTPError


def verify_shared_auth(workspace, root, settings, environment, primary_host, jar):
    from baobab_cli.services.java_runtime import resolve_java, workspace_java_args
    from baobab_cli.services.load_testing import stop_owned_process
    report = {"status": "starting", "checks": [], "replica_pids": []}
    process = None
    try:
        with socket.socket() as listener:
            listener.bind(("127.0.0.1", 0))
            port = listener.getsockname()[1]
        host = f"http://127.0.0.1:{port}"
        options = dict(settings, **{"server.port": str(port)})
        command = [resolve_java(), *workspace_java_args(workspace.root),
                   f"-Dbaobab.bootstrap.workspaceRoot={root / 'workspace'}", "-jar", str(jar),
                   *[f"--{key}={value}" for key, value in options.items()]]

        def launch():
            with (root / "replica.log").open("ab") as output:
                replica = subprocess.Popen(command, cwd=workspace.root, env=environment, stdout=output,
                    stderr=subprocess.STDOUT, creationflags=subprocess.CREATE_NO_WINDOW if os.name == "nt" else 0,
                    start_new_session=os.name != "nt")
            report["replica_pids"].append(replica.pid)
            return replica

        def ready(replica):
            deadline = time.monotonic() + 180
            while time.monotonic() < deadline:
                if replica.poll() is not None:
                    raise ValueError("Authentication replica exited before readiness; inspect replica.log")
                try:
                    with urlopen(host + "/actuator/health/readiness", timeout=3) as response:
                        healthy = json.load(response).get("status") == "UP"
                except (OSError, ValueError):
                    healthy = False
                if healthy:
                    authorization = "Basic " + base64.b64encode(b"developer-client:developer-secret").decode()
                    request = Request(host + "/api/testing/identity", headers={"Authorization": authorization})
                    with urlopen(request, timeout=15) as identity:
                        if json.load(identity).get("runId") != settings["baobab.testing.run-id"]:
                            raise ValueError("Authentication replica identity mismatch")
                    return
                time.sleep(0.5)
            raise ValueError("Authentication replica readiness timeout")

        def call(server, path, *, token=None, body=None, expected=200):
            headers = {"X-Baobab-Tenant": "default", "Content-Type": "application/json"}
            if token: headers["Authorization"] = "Bearer " + token
            request = Request(server + path, headers=headers,
                              data=json.dumps(body).encode() if body is not None else None)
            try:
                response = urlopen(request, timeout=15)
            except HTTPError as error:
                response = error
            with response:
                if response.status != expected:
                    raise ValueError(f"Authentication verification expected HTTP {expected}, got {response.status}")
                raw = response.read()
                return json.loads(raw) if raw else {}, response.headers

        process = launch(); ready(process)
        credentials = {"username": "developer@baobab.local", "password": "developer-secret"}
        login, _ = call(primary_host, "/api/auth/login", body=credentials)
        token = login["accessToken"]
        user, _ = call(host, "/api/auth/me", token=token)
        if user.get("tenantId") != "default": raise ValueError("Wrong replica identity tenant")
        report["checks"].append("login on node A resolves on node B")
        stop_owned_process(process)
        process = launch(); ready(process)
        call(host, "/api/auth/me", token=token)
        report["checks"].append("session survives node B restart")
        call(host, "/api/auth/logout", token=token, body={}, expected=204)
        call(primary_host, "/api/auth/me", token=token, expected=401)
        report["checks"].append("logout on node B revokes token on node A")
        for index in range(10):
            call(primary_host if index % 2 == 0 else host, "/api/auth/login",
                 body={"username": "rate-limit-probe", "password": "incorrect"}, expected=401)
        _, headers = call(host, "/api/auth/login", body={"username": "rate-limit-probe", "password": "incorrect"}, expected=429)
        if not headers.get("Retry-After"): raise ValueError("Missing rate limit retry header")
        report["checks"].append("account attempts are limited across nodes with HTTP 429 and Retry-After")
        report["status"] = "passed"
    except BaseException:
        report["status"] = "failed"
        raise
    finally:
        try:
            if process is not None: stop_owned_process(process)
        finally:
            report["replica_stopped"] = process is None or process.poll() is not None
            (root / "auth-verification.json").write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    return report
