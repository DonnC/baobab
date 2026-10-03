"""Built-in workloads. Refuse mutations until the isolated server proves its identity."""
import os
import json
from pathlib import Path
from functools import partial
from urllib.parse import quote, urlparse
from uuid import UUID, uuid4
from locust import HttpUser, between, task, events
from locust.exception import StopUser

RUN_ID = os.environ.get("BAOBAB_LOAD_RUN_ID", "")
HOST = os.environ.get("BAOBAB_LOAD_HOST", "")
SCENARIO = os.environ.get("BAOBAB_LOAD_SCENARIO", "mixed")
ITERATIONS = 0
PEAK_USERS = 0
UUID(RUN_ID)
if urlparse(HOST).hostname != "127.0.0.1" or SCENARIO not in {"read", "mixed", "security"}:
    raise ValueError("This workload only runs through the isolated Baobab CLI runner")


@events.request.add_listener
def observe_concurrency(**kwargs):
    global PEAK_USERS
    if ACTIVE_ENVIRONMENT is not None and ACTIVE_ENVIRONMENT.runner is not None:
        PEAK_USERS = max(PEAK_USERS, ACTIVE_ENVIRONMENT.runner.user_count)


ACTIVE_ENVIRONMENT = None


@events.init.add_listener
def remember_environment(environment, **kwargs):
    global ACTIVE_ENVIRONMENT
    ACTIVE_ENVIRONMENT = environment


@events.quitting.add_listener
def final_summary(environment, **kwargs):
    total = environment.stats.total
    operations = [{"method": entry.method, "name": entry.name, "requests": entry.num_requests,
                   "failures": entry.num_failures, "requests_per_second": entry.total_rps,
                   "mean_ms": entry.avg_response_time,
                   "p50_ms": entry.get_response_time_percentile(0.50),
                   "p95_ms": entry.get_response_time_percentile(0.95),
                   "p99_ms": entry.get_response_time_percentile(0.99)}
                  for entry in environment.stats.entries.values()]
    summary = {"requests": total.num_requests, "failures": total.num_failures,
               "peak_users": PEAK_USERS, "operations": operations,
               "successful_api_writes": sum(row["requests"] - row["failures"] for row in operations
                    if row["method"] in {"POST", "PUT", "PATCH", "DELETE"}),
               "completed_iterations": ITERATIONS, "user_exceptions": len(environment.runner.exceptions),
               "p50_ms": total.get_response_time_percentile(0.50),
               "p95_ms": total.get_response_time_percentile(0.95),
               "p99_ms": total.get_response_time_percentile(0.99), "requests_per_second": total.total_rps}
    root = Path(os.environ["BAOBAB_LOAD_RESULTS"])
    (root / "summary.json").write_text(json.dumps(summary, indent=2) + "\n", encoding="utf-8")
    if total.num_requests == 0 or total.num_failures or ITERATIONS == 0 or summary["user_exceptions"]:
        environment.process_exit_code = 1


class DocumentUser(HttpUser):
    wait_time = between(0.05, 0.2)

    def on_start(self):
        if self.host != HOST:
            raise StopUser("Host override is forbidden")
        self.tenant = "tenant-alpha" if int(uuid4().hex, 16) % 2 else "default"
        self.client.auth = ("developer-client", "developer-secret")
        self.client.request = partial(self.client.request, timeout=(5, 10))
        self.client.headers.update({"X-Baobab-Tenant": self.tenant})
        with self.client.get("/api/testing/identity", catch_response=True) as response:
            if response.status_code != 200 or response.json().get("runId") != RUN_ID:
                response.failure("Not the owned disposable test server")
                raise StopUser()
        self.seed = self.create_project("seed")
        if not self.seed:
            raise StopUser()

    def create_project(self, prefix):
        name = f"locust-{prefix}-{uuid4().hex}"
        with self.client.post("/api/document/Project", name="create Project", catch_response=True,
                              json={"project_name": name, "status": "Planning", "start_date": "2026-01-01",
                                    "description": "Locust isolated fixture"}) as response:
            if response.status_code != 201:
                response.failure(f"Create returned {response.status_code}")
                return None
            payload = response.json()
            if payload.get("project_name") != name:
                response.failure("Created document did not preserve project_name")
                return None
            return payload.get("name") or payload.get("id")

    @task
    def workload(self):
        global ITERATIONS
        if SCENARIO == "read":
            self.read(self.seed)
        elif SCENARIO == "security":
            self.security(self.seed)
        else:
            name = self.create_project("crud")
            if not name:
                return
            path = "/api/document/Project/" + quote(name, safe="")
            try:
                self.read(name)
                with self.client.put(path, name="update Project", json={"description": "updated"},
                                     catch_response=True) as response:
                    if response.status_code != 200 or response.json().get("description") != "updated":
                        response.failure("Update failed or was not preserved")
                with self.client.get(path, name="verify update", catch_response=True) as response:
                    if response.status_code != 200 or response.json().get("description") != "updated":
                        response.failure("Read-after-write did not preserve update")
                self.security(name)
            finally:
                with self.client.delete(path, name="delete Project", catch_response=True) as response:
                    if response.status_code != 204:
                        response.failure("Delete did not return 204")
            with self.client.get(path, name="verify deletion", catch_response=True) as response:
                if response.status_code == 404:
                    response.success()
                else:
                    response.failure("Deleted document still exists")
        ITERATIONS += 1

    def read(self, name):
        with self.client.get("/api/document/Project?limit=20", name="list Project", catch_response=True) as response:
            if response.status_code != 200 or not isinstance(response.json(), list) or len(response.json()) > 20:
                response.failure("Invalid list response")
        with self.client.get("/api/document/Project/" + quote(name, safe=""), name="read Project",
                             catch_response=True) as response:
            if response.status_code != 200 or not response.json().get("project_name"):
                response.failure("Missing fixture or invalid document response")

    def security(self, name):
        path = "/api/document/Project/" + quote(name, safe="")
        other = "default" if self.tenant == "tenant-alpha" else "tenant-alpha"
        with self.client.get(path, headers={"X-Baobab-Tenant": other}, name="cross-tenant denial",
                             catch_response=True) as response:
            if response.status_code in (403, 404):
                response.success()
            else:
                response.failure("Cross-tenant document exposure")
        with self.client.get(path, auth=("developer-client", "wrong-secret"),
                             name="invalid credential denial", catch_response=True) as response:
            if response.status_code == 401:
                response.success()
            else:
                response.failure("Invalid credential accepted")

    def on_stop(self):
        if getattr(self, "seed", None):
            self.client.delete("/api/document/Project/" + quote(self.seed, safe=""), name="cleanup fixture")
