from pathlib import Path
import sys
import unittest
from unittest.mock import Mock, patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "tools"))
from demo_checks import wait_for_state


class DemoChecksTest(unittest.TestCase):
    def test_reconciliation_waits_for_inflight_action_and_worker_completion(self):
        fetch = Mock(side_effect=[{"state": state, "node": "recovery"}
                                  for state in ("RECONCILING", "READY", "COMPLETED")])
        with patch("demo_checks.time.sleep"):
            result = wait_for_state(fetch, "COMPLETED", previous=("RECONCILING",))
        self.assertEqual("COMPLETED", result["state"])
        self.assertEqual(3, fetch.call_count)

    def test_unexpected_uncertainty_still_fails_instead_of_being_ignored(self):
        with self.assertRaisesRegex(AssertionError, "Unexpected RECONCILING"):
            wait_for_state(lambda: {"state": "RECONCILING", "reason": "unknown"}, "WAITING")

    def test_known_previous_state_does_not_hide_a_timeout(self):
        with patch("demo_checks.time.monotonic", side_effect=[0, 0, 2]), patch("demo_checks.time.sleep"):
            with self.assertRaisesRegex(AssertionError, "Timed out awaiting COMPLETED"):
                wait_for_state(lambda: {"state": "RECONCILING", "node": "recovery"}, "COMPLETED",
                               timeout=1, previous=("RECONCILING",))
