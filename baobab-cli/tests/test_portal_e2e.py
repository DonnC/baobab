import json
import os
import tempfile
import unittest
from pathlib import Path
from unittest.mock import MagicMock, patch
from tests.test_local_setup import build_workspace
from baobab_cli.services.portal_e2e import run_portal_e2e


class PortalEndToEndSafetyTest(unittest.TestCase):
    def test_compiled_verification_keeps_disposable_paths_under_selected_runtime(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            workspace = build_workspace(root / 'dev')
            runtime = build_workspace(root / 'runtime')
            source = workspace.apps_dir / 'baobab-task/portals/operations'
            (source / 'node_modules/playwright').mkdir(parents=True)
            (source / 'node_modules/playwright/package.json').write_text('{}')
            browser = source / 'browser.exe'; browser.write_text('marker')
            with patch.dict(os.environ, {'CHROME_BIN': str(browser)}), \
                 patch('baobab_cli.services.portal_e2e.portal_source',return_value=(source,{'prefix':'/task-portal'})), \
                 patch('baobab_cli.services.portal_e2e.resolve_java',return_value='java'), \
                 patch('baobab_cli.services.portal_e2e.workspace_java_args',return_value=[]), \
                 patch('baobab_cli.services.portal_e2e.provenance',return_value={}), \
                 patch('baobab_cli.services.portal_e2e.subprocess.Popen',side_effect=ValueError('stop before process')) as launch:
                with self.assertRaisesRegex(ValueError,'stop before process'):
                    run_portal_e2e(workspace,'task','operations',runtime=runtime)
                command = ' '.join(launch.call_args.args[0])
                self.assertIn(f'-Dbaobab.bootstrap.workspaceRoot={runtime.root}',command)
                self.assertIn(str((runtime.config_dir / 'test-runs').resolve()),command)
                self.assertNotIn(str((workspace.config_dir / 'test-runs').resolve()),command)
                self.assertEqual(runtime.root,launch.call_args.kwargs['cwd'])
            report = json.loads(next((runtime.config_dir/'test-runs').glob('*/portal-e2e.json')).read_text())
            self.assertTrue(report['compiled_only']); self.assertTrue(report['server_stopped'])

    def test_wrong_app_is_rejected_before_any_server_action(self):
        with patch('baobab_cli.services.portal_e2e.portal_source') as lookup:
            with self.assertRaises(ValueError): run_portal_e2e(None, 'customer', 'operations')
            lookup.assert_not_called()

    def test_unowned_server_never_receives_seed_writes_and_owned_process_is_stopped(self):
        with tempfile.TemporaryDirectory() as temporary:
            workspace = build_workspace(Path(temporary))
            source = workspace.apps_dir / 'baobab-task/portals/operations'
            (source / 'node_modules/playwright').mkdir(parents=True)
            (source / 'node_modules/playwright/package.json').write_text('{}')
            browser = source / 'browser.exe'; browser.write_text('test executable marker')
            process = MagicMock(); process.pid = 123; process.poll.return_value = None
            response = MagicMock(); response.__enter__.return_value.read.return_value = b'{"runId":"not-our-server"}'
            listener = MagicMock(); listener.__enter__.return_value.getsockname.return_value = ('127.0.0.1', 45678)
            with patch.dict(os.environ, {'CHROME_BIN':str(browser),'BAOBAB_DATASOURCE_URL':'jdbc:h2:file:user-data','SPRING_PROFILES_ACTIVE':'production'}), \
                 patch('baobab_cli.services.portal_e2e.portal_source',return_value=(source,{'prefix':'/task-portal'})), \
                 patch('baobab_cli.services.portal_e2e.server_jar_path',return_value=workspace.server_dir/'test.jar'), \
                 patch('baobab_cli.services.portal_e2e.resolve_java',return_value='test-java'), \
                 patch('baobab_cli.services.portal_e2e.workspace_java_args',return_value=[]), \
                 patch('baobab_cli.services.portal_e2e.provenance',return_value={}), \
                 patch('baobab_cli.services.portal_e2e.socket.socket',return_value=listener), \
                 patch('baobab_cli.services.portal_e2e.subprocess.Popen',return_value=process) as launch, \
                 patch('baobab_cli.services.portal_e2e.wait_until_ready'), \
                 patch('baobab_cli.services.portal_e2e.urlopen',return_value=response), \
                 patch('baobab_cli.services.portal_e2e.seed_task_portal') as seed, \
                 patch('baobab_cli.services.portal_e2e.stop_owned_process',side_effect=lambda p: p.poll.configure_mock(return_value=0)) as stop:
                with self.assertRaisesRegex(ValueError,'Unowned'):
                    run_portal_e2e(workspace,'task','operations')
                seed.assert_not_called(); stop.assert_called_once_with(process)
                command = ' '.join(launch.call_args.args[0])
                self.assertIn('--baobab.datasource.url=jdbc:h2:mem:',command)
                self.assertNotIn('user-data',command)
                self.assertNotIn('BAOBAB_DATASOURCE_URL',launch.call_args.kwargs['env'])
                self.assertNotIn('SPRING_PROFILES_ACTIVE',launch.call_args.kwargs['env'])
            manifests = list((workspace.config_dir/'test-runs').glob('*/portal-e2e.json'))
            manifest=json.loads(manifests[0].read_text())
            self.assertEqual('failed',manifest['status']); self.assertTrue(manifest['server_stopped'])
