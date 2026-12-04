import tempfile
import unittest
from pathlib import Path

from baobab_cli.services.operation_lock import dev_watcher_lock
from tests.test_app_install import build_workspace


class DevWatcherLockTest(unittest.TestCase):
    def test_a_second_watcher_is_refused_until_the_first_stops(self):
        with tempfile.TemporaryDirectory() as temp:
            workspace = build_workspace(Path(temp))
            with dev_watcher_lock(workspace):
                with self.assertRaisesRegex(ValueError, 'already watching this workspace \\(process \\d+\\)'):
                    with dev_watcher_lock(workspace):
                        pass
            with dev_watcher_lock(workspace):
                pass


if __name__ == '__main__':
    unittest.main()
