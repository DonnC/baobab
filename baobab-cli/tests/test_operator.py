import json
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch, Mock
from typer.testing import CliRunner
from baobab_cli.cli import app
from baobab_cli.services import operator, release
from baobab_cli.services.workspace import find_root


class OperatorTest(unittest.TestCase):
    def test_version_and_prefix_validation(self):
        result = CliRunner().invoke(app, ['--version'])
        self.assertEqual(0, result.exit_code, result.output)
        self.assertIn('baobab-cli', result.output)
        self.assertIn('Python', result.output)
        for prefix in ('', '/baobab', '/internal/baobab'):
            self.assertEqual(prefix, operator.validate_settings(operator.DEFAULTS | {'context_path': prefix})['context_path'])
        for prefix in ('baobab', '/baobab/', '/..', '/a?b', '//baobab'):
            with self.assertRaises(ValueError): operator.validate_settings(operator.DEFAULTS | {'context_path': prefix})

    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.runtime = release.runtime_workspace(self.root / 'runtime', create=True)
        self.runner = CliRunner()

    def test_nearest_runtime_and_explicit_target(self):
        child = self.runtime.files_dir / 'nested'; child.mkdir()
        with patch('pathlib.Path.cwd', return_value=child):
            self.assertEqual((self.runtime.root, True), find_root())
        self.assertEqual((self.runtime.root, True), find_root(self.runtime.root))
        with self.assertRaises(ValueError): find_root(self.root)

    def test_saved_port_reused_and_failed_start_does_not_save(self):
        with patch.object(release, 'start_runtime', return_value='ready') as start:
            operator.lifecycle(self.runtime, 'start', port=8123)
            operator.lifecycle(self.runtime, 'start')
            self.assertEqual(8123, start.call_args.args[1])
        with patch.object(release, 'start_runtime', side_effect=ValueError('failed')):
            with self.assertRaises(ValueError): operator.lifecycle(self.runtime, 'start', port=8124)
        self.assertEqual(8123, operator.settings(self.runtime)['port'])

    def test_systemd_routes_to_correct_unit_without_java_spawn(self):
        operator.save_settings(self.runtime, {'port': 8081, 'manager': 'systemd', 'service': 'baobab.service'})
        shown = Mock(returncode=0, stdout=f'WorkingDirectory={self.runtime.root}\nExecStart={self.runtime.server_dir / "server.jar"}', stderr='')
        with patch.object(operator.sys, 'platform', 'linux'), patch.object(operator.subprocess, 'run', return_value=shown) as run, patch.object(release, 'validate_runtime'), patch.object(release, 'start_runtime') as java:
            operator.lifecycle(self.runtime, 'restart')
            self.assertEqual(['systemctl', '--no-ask-password', 'restart', 'baobab.service'], run.call_args.args[0])
            java.assert_not_called()

    def test_wrong_systemd_unit_fails_closed(self):
        operator.save_settings(self.runtime, {'port': 8081, 'manager': 'systemd', 'service': 'other.service'})
        with patch.object(operator.sys, 'platform', 'linux'), patch.object(operator.subprocess, 'run', return_value=Mock(returncode=0, stdout='WorkingDirectory=/other\nExecStart=/other/server.jar', stderr='')) as run:
            with self.assertRaisesRegex(ValueError, 'does not belong'): operator.lifecycle(self.runtime, 'stop')
            self.assertEqual(1, run.call_count)

    def test_installer_sudo_is_noninteractive_and_limited_to_fixed_unit(self):
        operator.save_settings(self.runtime, {'manager': 'systemd', 'service_sudo': True})
        shown = Mock(returncode=0, stdout=f'WorkingDirectory={self.runtime.root}\nExecStart={self.runtime.server_dir / "server.jar"}', stderr='')
        with patch.object(operator.sys, 'platform', 'linux'), patch.object(operator.subprocess, 'run', return_value=shown) as run:
            operator.lifecycle(self.runtime, 'stop')
            self.assertEqual(['sudo', '-n', '--', '/usr/bin/systemctl', '--no-ask-password', 'stop', 'baobab.service'], run.call_args.args[0])
            operator.systemctl(self.runtime, operator.settings(self.runtime), 'is-active')
            self.assertEqual(['systemctl', '--no-ask-password', 'is-active', 'baobab.service'], run.call_args.args[0])
        for changes in ({'service_sudo': 'yes'}, {'service_sudo': True, 'service': 'other.service'},
                        {'service_sudo': True, 'manager': 'cli'}):
            with self.assertRaises(ValueError): operator.validate_settings(operator.DEFAULTS | changes)

    def test_unknown_systemd_action_is_rejected_before_subprocess(self):
        with patch.object(operator.subprocess, 'run') as run:
            with self.assertRaises(ValueError): operator.systemctl(self.runtime, operator.DEFAULTS, 'enable')
            run.assert_not_called()

    def test_cli_commands_and_unknown_directory(self):
        with patch('pathlib.Path.cwd', return_value=self.runtime.files_dir), patch.object(operator, 'lifecycle', return_value='ready') as life:
            result = self.runner.invoke(app, ['start'])
            self.assertEqual(0, result.exit_code, result.output)
            self.assertEqual('start', life.call_args.args[1])
        with patch('pathlib.Path.cwd', return_value=self.root):
            result = self.runner.invoke(app, ['status'])
            self.assertNotEqual(0, result.exit_code)
            self.assertIn('Not inside', result.output)

    def test_runtime_install_checks_before_stop_and_never_builds(self):
        with patch('pathlib.Path.cwd', return_value=self.runtime.root), patch.object(release, 'read_bundle', side_effect=ValueError('bad package')), patch.object(operator, 'lifecycle') as life:
            result = self.runner.invoke(app, ['app', 'install', 'source.zip'])
            self.assertNotEqual(0, result.exit_code)
            life.assert_not_called()

    def test_invalid_settings_fail_closed(self):
        for value in [{'port': 70000}, {'manager': 'unknown'}, {'service': '--bad'}]:
            with self.assertRaises(ValueError): operator.save_settings(self.runtime, value)

    def test_development_root_detected_and_target_honored(self):
        from tests.test_app_install import build_workspace
        from baobab_cli.services.workspace import resolve_workspace
        dev = build_workspace(self.root / 'dev')
        (dev.root / 'pom.xml').write_text('<project/>')
        with patch('pathlib.Path.cwd', return_value=self.runtime.root):
            self.assertEqual(dev.root.resolve(), resolve_workspace(dev.root).root)
        with patch('pathlib.Path.cwd', return_value=dev.root), patch('baobab_cli.commands.runtime.local_status', return_value={
                'engine': {'running': True, 'ready': True, 'pid': 42, 'url': 'http://127.0.0.1:8080'},
                'desk': {'running': False, 'ready': False, 'pid': None, 'url': 'http://127.0.0.1:4200'}}) as status:
            result = self.runner.invoke(app, ['status'])
            self.assertEqual(0, result.exit_code, result.output)
            self.assertIn('API  ready', result.output)
            self.assertIn('Desk stopped', result.output)
            status.assert_called_once()

    def test_start_and_stop_are_runtime_only_in_a_clone(self):
        from tests.test_app_install import build_workspace
        dev = build_workspace(self.root / 'dev')
        for command in ('start', 'stop', 'restart'):
            with patch('pathlib.Path.cwd', return_value=dev.root), patch.object(operator, 'lifecycle') as life:
                result = self.runner.invoke(app, [command])
                self.assertNotEqual(0, result.exit_code)
                self.assertIn('baobab up', result.output)
                life.assert_not_called()

    def test_status_check_fails_unless_ready_and_probes_routes_when_up(self):
        with patch('pathlib.Path.cwd', return_value=self.runtime.root), patch.object(release, 'validate_runtime'):
            with patch('baobab_cli.services.operator.urlopen', side_effect=OSError('refused')):
                self.assertEqual(0, self.runner.invoke(app, ['status']).exit_code)
                result = self.runner.invoke(app, ['status', '--check'])
                self.assertNotEqual(0, result.exit_code)
                self.assertIn('not ready', result.output)
            with patch.object(operator, 'status', return_value={'owner_state': 'running', 'readiness': 'UP', 'port': 8081,
                                                                 'context_path': '', 'manager': 'cli', 'checksums': 'verified',
                                                                 'runtime': str(self.runtime.root)}), \
                    patch.object(operator, 'check_routes', return_value={'/actuator/health/readiness': 200}) as routes:
                result = self.runner.invoke(app, ['status', '--check'])
                self.assertEqual(0, result.exit_code, result.output)
                routes.assert_called_once()

    def test_removed_commands_are_gone(self):
        for command in (['engine', 'status'], ['local-status'], ['future'], ['setup', 'local'], ['release', 'start'],
                        ['release', 'stop'], ['release', 'status'], ['release', 'install'], ['app', 'package'],
                        ['app', 'backup'], ['app', 'restore']):
            result = self.runner.invoke(app, command)
            self.assertEqual(2, result.exit_code, command)  # Usage error: rejected before anything runs.

    def test_runtime_app_list_and_install_are_directory_aware(self):
        with patch('pathlib.Path.cwd', return_value=self.runtime.files_dir):
            result = self.runner.invoke(app, ['app', 'list'])
            self.assertEqual(0, result.exit_code, result.output)
            with patch('baobab_cli.services.managed_apps.install_new', return_value='snapshot') as install:
                result = self.runner.invoke(app, ['app', 'install', 'task.zip', '--no-restart'])
                self.assertEqual(0, result.exit_code, result.output)
                self.assertFalse(install.call_args.kwargs['restart'])

    def test_configure_persists_and_invalid_service_is_rejected(self):
        with patch('pathlib.Path.cwd', return_value=self.runtime.root):
            result = self.runner.invoke(app, ['runtime', 'configure', '--port', '8123', '--context-path', '/baobab'])
            self.assertEqual(0, result.exit_code, result.output)
            self.assertEqual(8123, operator.settings(self.runtime)['port'])
            self.assertEqual('/baobab', operator.settings(self.runtime)['context_path'])
            result = self.runner.invoke(app, ['runtime', 'configure', '--service', '--evil'])
            self.assertNotEqual(0, result.exit_code)

    def test_systemd_failure_does_not_fall_back_to_cli(self):
        operator.save_settings(self.runtime, {'manager': 'systemd'})
        shown = Mock(returncode=0, stdout=f'WorkingDirectory={self.runtime.root}\nExecStart={self.runtime.server_dir / "server.jar"}', stderr='')
        denied = Mock(returncode=1, stdout='', stderr='Access denied')
        with patch.object(operator.sys, 'platform', 'linux'), patch.object(operator.subprocess, 'run', side_effect=[shown, denied]), patch.object(release, 'validate_runtime'), patch.object(release, 'start_runtime') as java:
            with self.assertRaisesRegex(ValueError, 'Access denied'): operator.lifecycle(self.runtime, 'start')
            java.assert_not_called()

    def test_logs_missing_and_tail(self):
        self.assertIn('No log', operator.logs(self.runtime, 2))
        log = self.runtime.config_dir / 'logs/engine.out.log'; log.parent.mkdir()
        log.write_text('one\ntwo\nthree\n')
        self.assertEqual('two\nthree\n', operator.logs(self.runtime, 2))
