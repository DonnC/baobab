"""Comparable fixed-fixture writes/dispatches with real HTTP auth and permission checks."""
import json
import os
import random
import time
from pathlib import Path
from urllib.parse import urlparse
from uuid import UUID, uuid4
from locust import HttpUser, between, task, events
from locust.exception import StopUser

from baobab_cli.services.call_benchmarks import PATHS

RUN_ID = os.environ["BAOBAB_LOAD_RUN_ID"]
HOST = os.environ["BAOBAB_LOAD_HOST"]
PATH = os.environ["BAOBAB_CALL_PATH"]
BATCH = int(os.environ["BAOBAB_CALL_BATCH"])
TOKENS = json.loads(os.environ["BAOBAB_CALL_TOKENS"])
FIXTURES = json.loads(os.environ.get("BAOBAB_CALL_FIXTURES", "{}"))
UUID(RUN_ID)
if urlparse(HOST).hostname != "127.0.0.1" or PATH not in PATHS or not 1 <= BATCH <= 100:
    raise ValueError("Only the guarded disposable CLI benchmark runner is supported")

UNITS = 0
ITERATIONS = 0
PEAK = 0
ENVIRONMENT = None
EXECUTION_NS_TOTAL = 0
EXECUTION_COUNT = 0
TARGET_REACHED_AT = None
SAMPLES = []
SAMPLER = None
RESOURCE_ABORT = None
STARTED_USERS = 0
COMPLETED_USERS = set()
IN_FLIGHT = 0
PEAK_IN_FLIGHT = 0
TARGET_USERS = 0


@events.init.add_listener
def initialize(environment, **kwargs):
    global ENVIRONMENT, SAMPLER, TARGET_USERS
    ENVIRONMENT = environment
    # Process samples give investigation evidence, not causal attribution. No secret-bearing command lines.
    import gevent
    import psutil
    own = psutil.Process()
    manifest = json.loads((Path(os.environ["BAOBAB_LOAD_RESULTS"]) / "run.json").read_text())
    TARGET_USERS = manifest["users"]
    server = psutil.Process(manifest["server_pid"])
    own.cpu_percent(); server.cpu_percent()

    def sample():
        global PEAK, TARGET_REACHED_AT, RESOURCE_ABORT
        while True:
            count = environment.runner.user_count
            PEAK = max(PEAK, count)
            if count >= manifest["users"] and TARGET_REACHED_AT is None:
                TARGET_REACHED_AT = time.time()
            try:
                SAMPLES.append({"time": time.time(), "users": count,
                                "generator_cpu_percent": own.cpu_percent(), "generator_rss_bytes": own.memory_info().rss,
                                "server_cpu_percent": server.cpu_percent(), "server_rss_bytes": server.memory_info().rss,
                                "host_available_bytes": psutil.virtual_memory().available})
                if SAMPLES[-1]["host_available_bytes"] < 512 * 1024 * 1024:
                    RESOURCE_ABORT = "Available host memory fell below the 512 MiB safety reserve"
                    environment.runner.quit()
                    return
            except psutil.Error:
                return
            gevent.sleep(1)
    SAMPLER = gevent.spawn(sample)


@events.quitting.add_listener
def finish(environment, **kwargs):
    if SAMPLER is not None:
        SAMPLER.kill()
    total = environment.stats.total
    interval = max(0.001, total.last_request_timestamp - total.start_time) if total.last_request_timestamp else 0
    operations = [{"method": e.method, "name": e.name, "requests": e.num_requests, "failures": e.num_failures,
                   "requests_per_second": e.total_rps, "mean_ms": e.avg_response_time,
                   "p50_ms": e.get_response_time_percentile(.50), "p95_ms": e.get_response_time_percentile(.95),
                   "p99_ms": e.get_response_time_percentile(.99)} for e in environment.stats.entries.values()]
    root = Path(os.environ["BAOBAB_LOAD_RESULTS"])
    log = root / "locust.log"
    forced_stop = log.exists() and "Not all users finished their tasks" in log.read_text(encoding="utf-8")
    summary = {"requests": total.num_requests, "failures": total.num_failures, "peak_users": PEAK,
               "completed_iterations": ITERATIONS, "user_exceptions": len(environment.runner.exceptions),
               "operations": operations, "successful_units": UNITS, "unit": PATHS[PATH]["unit"],
               "successful_units_per_second": UNITS / interval if interval else 0,
               "successful_api_writes": sum(e.num_requests - e.num_failures for e in environment.stats.entries.values()
                    if e.method == "POST" and e.name.startswith("benchmark ")),
               "requests_per_second": total.total_rps, "p50_ms": total.get_response_time_percentile(.50),
               "p95_ms": total.get_response_time_percentile(.95), "p99_ms": total.get_response_time_percentile(.99),
               "statistics_window_seconds": interval, "target_reached_at_epoch": TARGET_REACHED_AT,
               "seconds_at_target": max(0, time.time() - TARGET_REACHED_AT) if TARGET_REACHED_AT else 0,
               "execution_mean_ms": EXECUTION_NS_TOTAL / EXECUTION_COUNT / 1e6 if EXECUTION_COUNT else None,
               "resource_abort": RESOURCE_ABORT, "users_started": STARTED_USERS,
               "users_completed_iteration": len(COMPLETED_USERS), "forced_stop": forced_stop,
               "peak_in_flight_requests": PEAK_IN_FLIGHT,
               "coverage_status": "complete" if len(COMPLETED_USERS) >= TARGET_USERS and not forced_stop else "incomplete"}
    (root / "summary.json").write_text(json.dumps(summary, indent=2) + "\n", encoding="utf-8")
    (root / "resources.json").write_text(json.dumps(SAMPLES, indent=2) + "\n", encoding="utf-8")
    if (total.num_requests == 0 or total.num_failures or not ITERATIONS or summary["user_exceptions"]
            or RESOURCE_ABORT or forced_stop or len(COMPLETED_USERS) < TARGET_USERS):
        environment.process_exit_code = 1


class CallUser(HttpUser):
    wait_time = between(.05, .2)

    def on_start(self):
        global STARTED_USERS
        if self.host != HOST:
            raise StopUser("Host override is forbidden")
        tenant = random.choice(list(TOKENS))
        self.tenant = tenant
        STARTED_USERS += 1
        self.coverage_id = STARTED_USERS
        self.client.headers.update({"X-Baobab-Tenant": tenant, "Authorization": "Bearer " + TOKENS[tenant]})
        # Readiness/identity was verified by CLI before passing secrets or starting any workload.
        # A per-user identity request would artificially inflate load/ramp overhead at 10k users.

    @task
    def write(self):
        global IN_FLIGHT, PEAK_IN_FLIGHT
        IN_FLIGHT += 1
        PEAK_IN_FLIGHT = max(PEAK_IN_FLIGHT, IN_FLIGHT)
        try:
            self.perform_call()
        finally:
            IN_FLIGHT -= 1

    def perform_call(self):
        global UNITS, ITERATIONS, EXECUTION_NS_TOTAL, EXECUTION_COUNT
        if PATH.startswith("read-"):
            name = random.choice(FIXTURES[self.tenant])
            with self.client.get(f"/api/testing/benchmark/read/{PATH}?name={name}", name="benchmark " + PATH,
                                 timeout=(5, 10), catch_response=True) as response:
                if response.status_code != 200 or response.json().get("value") != name:
                    response.failure("Read did not return the expected tenant fixture")
                else:
                    UNITS += 1; ITERATIONS += 1
                    COMPLETED_USERS.add(self.coverage_id)
                    EXECUTION_NS_TOTAL += response.json()["executionNanos"]
                    EXECUTION_COUNT += 1
        elif PATH == "rest":
            name = "benchmark-" + str(uuid4())
            with self.client.post("/api/document/Project", name="benchmark rest", timeout=(5, 10), catch_response=True,
                    json={"project_name": name, "status": "Planning", "start_date": "2026-01-01",
                          "description": "Benchmark isolated fixture"}) as response:
                if response.status_code != 201:
                    response.failure(f"Create returned {response.status_code}")
                elif response.json().get("project_name") != name:
                    response.failure("Fixture changed")
                else:
                    UNITS += 1; ITERATIONS += 1
                    COMPLETED_USERS.add(self.coverage_id)
        else:
            with self.client.post(f"/api/testing/benchmark/{PATH}?count={BATCH}", name="benchmark " + PATH,
                                  timeout=(5, 10), catch_response=True) as response:
                if response.status_code != 200:
                    response.failure(f"Call returned {response.status_code}")
                elif response.json().get("units") != BATCH or response.json().get("unit") != PATHS[PATH]["unit"]:
                    response.failure("Incorrect units")
                else:
                    UNITS += BATCH; ITERATIONS += 1
                    COMPLETED_USERS.add(self.coverage_id)
                    EXECUTION_NS_TOTAL += response.json()["executionNanos"]
                    EXECUTION_COUNT += 1
