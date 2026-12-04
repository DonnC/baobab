import json
import tempfile
import unittest
import zipfile
from pathlib import Path

from tests.test_local_setup import build_workspace
from baobab_cli.services.installed_apps_state import (load_installed_apps_state, state_path, uninstall_installed_app,
                                                      upsert_installed_app)
from baobab_cli.services.sample_data import set_sample_data, ships_sample_data


class SampleDataTest(unittest.TestCase):
    def test_an_app_ships_sample_data_in_its_source_or_its_jar(self):
        with tempfile.TemporaryDirectory() as directory:
            module = Path(directory)
            self.assertFalse(ships_sample_data(module))
            with zipfile.ZipFile(module / 'app.jar', 'w') as archive:
                archive.writestr('baobab/data/sample/task.json', '{"records": []}')
            self.assertTrue(ships_sample_data(module))
            source = module / 'src/main/resources/baobab/data/sample'
            source.mkdir(parents=True)
            (source / 'task.json').write_text('{"records": []}')
            self.assertTrue(ships_sample_data(module))

    def test_the_request_is_kept_through_updates_and_cleared_by_uninstalling(self):
        with tempfile.TemporaryDirectory() as directory:
            workspace = build_workspace(Path(directory))
            upsert_installed_app(workspace, 'task', 'baobab-task')
            self.assertNotIn('sample_data', json.loads(state_path(workspace).read_text())['apps'][0])
            with self.assertRaisesRegex(ValueError, 'ships no sample data'):
                set_sample_data(workspace, 'task', True)

            source = workspace.apps_dir / 'baobab-task/src/main/resources/baobab/data/sample'
            source.mkdir(parents=True)
            (source / 'task.json').write_text('{"records": []}')
            set_sample_data(workspace, 'task', True)
            self.assertTrue(json.loads(state_path(workspace).read_text())['apps'][0]['sample_data'])

            upsert_installed_app(workspace, 'task', 'baobab-task')  # A rebuild or re-enable keeps the request.
            self.assertTrue(load_installed_apps_state(workspace).apps[0].sample_data)
            uninstall_installed_app(workspace, 'task')
            self.assertFalse(load_installed_apps_state(workspace).apps[0].sample_data)
            with self.assertRaisesRegex(ValueError, 'not installed'):
                set_sample_data(workspace, 'task', True)


if __name__ == '__main__':
    unittest.main()
