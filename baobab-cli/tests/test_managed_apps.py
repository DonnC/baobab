import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
from baobab_cli.services import managed_apps, release
from tests import test_release


class ManagedAppTest(unittest.TestCase):
    def test_unverified_package_folder_is_rejected_before_stopping_runtime(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            source = test_release.CompiledReleaseTest().fixture(root)
            package = release.package_compiled_app(source, 'task', root / 'task.zip', build=False)
            runtime = release.setup_runtime(release.write_bundle(root / 'server.zip', 'server', {'server.jar': b'fixture'}), root / 'runtime')
            (runtime.apps_dir / 'packages').mkdir()
            with patch.object(managed_apps.operator, 'lifecycle') as lifecycle:
                with self.assertRaisesRegex(ValueError, 'unverified app directory'):
                    managed_apps.install_new(runtime, package)
                lifecycle.assert_not_called()

    def test_reenable_retained_release_takes_backup_and_preserves_artifacts(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            source = test_release.CompiledReleaseTest().fixture(root)
            package = release.package_compiled_app(source, 'task', root / 'task.zip', build=False)
            runtime = release.setup_runtime(release.write_bundle(root / 'server.zip', 'server', {'server.jar': b'fixture'}), root / 'runtime')
            release.install_compiled_app(runtime, package)
            original = (runtime.apps_dir / 'baobab-task/app.jar').read_bytes()
            managed_apps.uninstall_installed_app(runtime, 'task')
            with patch.object(managed_apps, 'backup_runtime', return_value=root / 'snapshot') as backup:
                managed_apps.enable(runtime, 'task')
            backup.assert_called_once_with(runtime)
            entry = managed_apps.app_entry(runtime, 'task')
            self.assertTrue(entry.installed and entry.enabled)
            self.assertEqual(original, (runtime.apps_dir / 'baobab-task/app.jar').read_bytes())

    def test_failed_live_h2_comparison_retains_maintenance_and_snapshot(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            source = test_release.CompiledReleaseTest().fixture(root)
            package = release.package_compiled_app(source, 'task', root / 'task.zip', build=False)
            runtime = release.setup_runtime(release.write_bundle(root / 'server.zip', 'server', {'server.jar': b'fixture'}), root / 'runtime')
            (runtime.config_dir / 'production.properties').write_text(
                'spring.datasource.url=jdbc:h2:file:' + (runtime.config_dir / 'data/database').as_posix() + '\n')
            before = {'tables': {'PUBLIC.BUSINESS': {'columns': {}, 'constraints': [], 'rows': {'original': 1}}}}
            changed = {'tables': {'PUBLIC.BUSINESS': {'columns': {}, 'constraints': [], 'rows': {}}}}
            with patch.object(managed_apps, 'h2_capture', side_effect=[before, before, changed]), patch.object(managed_apps, 'boot_h2_candidate'):
                with self.assertRaisesRegex(ValueError, 'existing row'):
                    managed_apps.install_new(runtime, package, restart=False)
            gate = json.loads((runtime.state_dir / 'upgrade-maintenance.json').read_text())
            self.assertEqual('failed-app-install', gate['phase'])
            self.assertTrue((Path(gate['snapshot']) / 'snapshot.json').is_file())
            with self.assertRaisesRegex(ValueError, 'maintenance'):
                managed_apps.safety.require_start_allowed(runtime)

    def test_failed_h2_preservation_never_installs_app_into_source(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            source = test_release.CompiledReleaseTest().fixture(root)
            package = release.package_compiled_app(source, 'task', root / 'task.zip', build=False)
            server = release.write_bundle(root / 'server.zip', 'server', {'server.jar': b'fixture'})
            runtime = release.setup_runtime(server, root / 'runtime')
            (runtime.config_dir / 'production.properties').write_text(
                'spring.datasource.url=jdbc:h2:file:' + (runtime.config_dir / 'data/database').as_posix() + '\n')
            baseline = {'tables': {'public.business': {'columns': {'id': {'type': 'int'}}, 'constraints': [], 'rows': {'original': 1}}}}
            changed = {'tables': {'public.business': {'columns': {'id': {'type': 'int'}}, 'constraints': [], 'rows': {'changed': 1}}}}
            with patch.object(managed_apps, 'h2_capture', side_effect=[baseline, changed]), patch.object(managed_apps, 'boot_h2_candidate'):
                with self.assertRaisesRegex(ValueError, 'existing row'):
                    managed_apps.install_new(runtime, package, restart=False)
            self.assertEqual([], json.loads((runtime.config_dir / 'installed-apps.json').read_text())['apps'])
            self.assertFalse((runtime.apps_dir / 'baobab-task').exists())

    def test_existing_app_refused_before_stopping_runtime(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            source = test_release.CompiledReleaseTest().fixture(root)
            package = release.package_compiled_app(source, 'task', root / 'task.zip', build=False)
            runtime = release.runtime_workspace(root / 'runtime', create=True)
            release.install_compiled_app(runtime, package)
            with patch.object(managed_apps.operator, 'lifecycle') as lifecycle:
                with self.assertRaisesRegex(ValueError, 'already exists'):
                    managed_apps.install_new(runtime, package)
                lifecycle.assert_not_called()

    def test_postgres_requires_rehearsal_before_stopping(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            source = test_release.CompiledReleaseTest().fixture(root)
            package = release.package_compiled_app(source, 'task', root / 'task.zip', build=False)
            runtime = release.runtime_workspace(root / 'runtime', create=True)
            (runtime.config_dir / 'production.properties').write_text('spring.datasource.url=jdbc:postgresql://localhost/business\n')
            with patch.object(managed_apps.operator, 'lifecycle') as lifecycle:
                with self.assertRaisesRegex(ValueError, 'separate empty'):
                    managed_apps.install_new(runtime, package)
                lifecycle.assert_not_called()

    def test_external_h2_is_refused(self):
        with tempfile.TemporaryDirectory() as temp:
            runtime = release.runtime_workspace(Path(temp) / 'runtime', create=True)
            with self.assertRaisesRegex(ValueError, 'External H2'):
                managed_apps.h2_location(runtime, {'spring.datasource.url': 'jdbc:h2:file:/unmanaged/business'})

    def test_h2_init_is_refused(self):
        with tempfile.TemporaryDirectory() as temp:
            runtime = release.runtime_workspace(Path(temp) / 'runtime', create=True)
            with self.assertRaisesRegex(ValueError, 'without INIT'):
                managed_apps.h2_location(runtime, {'spring.datasource.url': 'jdbc:h2:file:local;INIT=RUNSCRIPT FROM x'})

    def test_h2_uses_framework_credentials_and_rejects_conflicting_aliases(self):
        with tempfile.TemporaryDirectory() as temp:
            runtime = release.runtime_workspace(Path(temp) / 'runtime', create=True)
            config = {'baobab.datasource.url': 'jdbc:h2:file:' + (runtime.config_dir / 'data/database').as_posix(),
                      'baobab.datasource.username': 'custom', 'baobab.datasource.password': 'fixture'}
            self.assertEqual(('custom', 'fixture'), managed_apps.h2_location(runtime, config)[2:])
            config['spring.datasource.password'] = 'different'
            with self.assertRaisesRegex(ValueError, 'Conflicting datasource credentials'):
                managed_apps.h2_location(runtime, config)

    def test_cold_snapshot_preserves_all_managed_files_and_excludes_recursion(self):
        with tempfile.TemporaryDirectory() as temp:
            runtime = release.runtime_workspace(Path(temp) / 'runtime', create=True)
            (runtime.files_dir / 'evidence.txt').write_text('keep')
            output = runtime.backups_dir / 'snapshot'
            with patch.object(managed_apps.safety, 'assert_stopped'), patch.object(release, 'validate_runtime'):
                managed_apps.cold_snapshot(runtime, output)
            self.assertEqual((output / 'runtime/.baobab/files/evidence.txt').read_text(), 'keep')
            self.assertFalse((output / 'runtime/.baobab/backups').exists())
            self.assertTrue(json.loads((output / 'snapshot.json').read_text())['files'])
