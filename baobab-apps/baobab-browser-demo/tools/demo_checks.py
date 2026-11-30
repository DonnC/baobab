"""Import-safe live-demo polling; an action's source state can precede its receipt."""
import time


def wait_for_state(fetch, expected, *, timeout=120, previous=()):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        run = fetch()
        if run["state"] == expected:
            return run
        if run["state"] in {"BLOCKED", "FAILED", "STOPPED", "RECONCILING"} - set(previous):
            raise AssertionError(f'Unexpected {run["state"]}: {run.get("reason")}')
        time.sleep(.5)
    raise AssertionError(f'Timed out awaiting {expected}: {run["state"]} / {run["node"]}')
