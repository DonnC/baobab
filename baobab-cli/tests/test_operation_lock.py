from pathlib import Path
import tempfile
import unittest
from tests.test_local_setup import build_workspace
from baobab_cli.services.operation_lock import workspace_operation


class OperationLockTest(unittest.TestCase):
    def test_conflicting_operations_fail_and_lock_is_released_after_error(self):
        with tempfile.TemporaryDirectory() as directory:
            workspace = build_workspace(Path(directory))
            with workspace_operation(workspace):
                with self.assertRaisesRegex(ValueError, "Another Baobab"):
                    with workspace_operation(workspace):
                        self.fail("A second operation must not acquire the lock")
            with self.assertRaisesRegex(RuntimeError, "test failure"):
                with workspace_operation(workspace):
                    raise RuntimeError("test failure")
            with workspace_operation(workspace):
                pass
