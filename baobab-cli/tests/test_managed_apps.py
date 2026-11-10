import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import Mock, patch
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
                with self.assertRaisesRegex(ValueError, 'writers-paused'):
                    managed_apps.install_new(runtime, package)
                lifecycle.assert_not_called()

    def postgres_install(self, root, *, can_create=True, rehearse_error=None, database=None):
        source = test_release.CompiledReleaseTest().fixture(root)
        package = release.package_compiled_app(source, 'task', root / 'task.zip', build=False)
        runtime = release.runtime_workspace(root / 'runtime', create=True)
        (runtime.config_dir / 'production.properties').write_text('spring.datasource.url=jdbc:postgresql://db.internal:5432/business\n')
        database = database or Mock()
        database.can_create_databases.return_value = can_create
        database.create_database.side_effect = lambda name: Mock(url=f'jdbc:postgresql://db.internal:5432/{name}',
                                                                 username='baobab', password='pw')
        calls = {}
        with (
                patch.object(managed_apps.safety, 'postgres_config', return_value=database),
                patch.object(managed_apps.release, 'validate_runtime'),
                patch.object(managed_apps.operator, 'lifecycle') as lifecycle,
                patch.object(managed_apps.safety, 'assert_stopped'),
                patch.object(managed_apps.safety, 'identity', return_value={'fingerprint': 'f', 'epoch': 0}),
                patch.object(managed_apps.safety, 'prepare'),
                patch.object(managed_apps.safety, 'rehearse', side_effect=rehearse_error) as rehearse,
                patch.object(managed_apps.safety, 'apply'), patch.object(managed_apps.safety, 'accept'),
        ):
            try:
                managed_apps.install_new(runtime, package, restart=False, writers_paused=True, side_effects_isolated=True)
            finally:
                calls.update(lifecycle=lifecycle, rehearse=rehearse)
        return database, calls

    def test_postgres_creates_and_drops_its_own_rehearsal_database(self):
        with tempfile.TemporaryDirectory() as temp:
            database, calls = self.postgres_install(Path(temp))
            name = database.create_database.call_args.args[0]
            self.assertRegex(name, r'^baobab_rehearsal_task_[0-9a-f]{8}$')
            url, user, password = calls['rehearse'].call_args.args[1:4]
            self.assertEqual((f'jdbc:postgresql://db.internal:5432/{name}', 'baobab', 'pw'), (url, user, password))
            database.drop_database.assert_called_once_with(name)

    def test_postgres_role_without_createdb_is_refused_before_stopping(self):
        with tempfile.TemporaryDirectory() as temp:
            with self.assertRaisesRegex(ValueError, 'cannot create databases.*No runtime was stopped'):
                self.postgres_install(Path(temp), can_create=False)

    def test_failed_rehearsal_keeps_the_created_database(self):
        with tempfile.TemporaryDirectory() as temp:
            database = Mock()
            with self.assertRaisesRegex(ValueError, 'rows differ'):
                self.postgres_install(Path(temp), rehearse_error=ValueError('rows differ'), database=database)
            database.create_database.assert_called_once()
            database.drop_database.assert_not_called()

    def installed_app(self, root, datasource='jdbc:postgresql://db.internal:5432/business'):
        source = test_release.CompiledReleaseTest().fixture(root)
        package = release.package_compiled_app(source, 'task', root / 'task.zip', build=False)
        runtime = release.runtime_workspace(root / 'runtime', create=True)
        release.install_compiled_app(runtime, package)
        (runtime.config_dir / 'production.properties').write_text(f'spring.datasource.url={datasource}\n')
        return runtime, package

    def test_update_refuses_an_app_that_is_not_installed(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            source = test_release.CompiledReleaseTest().fixture(root)
            package = release.package_compiled_app(source, 'task', root / 'task.zip', build=False)
            runtime = release.runtime_workspace(root / 'runtime', create=True)
            (runtime.config_dir / 'production.properties').write_text('spring.datasource.url=jdbc:postgresql://localhost/business\n')
            with patch.object(managed_apps.operator, 'lifecycle') as lifecycle:
                with self.assertRaisesRegex(ValueError, 'not installed.*app install'):
                    managed_apps.update_app(runtime, package, writers_paused=True, side_effects_isolated=True)
                lifecycle.assert_not_called()

    def test_update_is_refused_on_h2_before_stopping(self):
        with tempfile.TemporaryDirectory() as temp:
            runtime, package = self.installed_app(Path(temp), 'jdbc:h2:file:./.baobab/data/baobab')
            with patch.object(managed_apps.operator, 'lifecycle') as lifecycle:
                with self.assertRaisesRegex(ValueError, 'H2 runtimes cannot update'):
                    managed_apps.update_app(runtime, package, writers_paused=True, side_effects_isolated=True)
                lifecycle.assert_not_called()

    def test_update_requires_the_precautions_before_stopping(self):
        with tempfile.TemporaryDirectory() as temp:
            runtime, package = self.installed_app(Path(temp))
            with patch.object(managed_apps.operator, 'lifecycle') as lifecycle:
                with self.assertRaisesRegex(ValueError, 'writers-paused'):
                    managed_apps.update_app(runtime, package)
                lifecycle.assert_not_called()

    def test_update_refuses_an_edited_migration_before_stopping(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            runtime, package = self.installed_app(root)
            manifest, files = release.read_bundle(package, 'app')
            changelog = next(name for name in files if name.startswith('db/changelog/'))
            files[changelog] = files[changelog] + b'\n<!-- edited after release -->\n'
            edited = release.write_bundle(root / 'edited.zip', 'app', files, app_id=manifest['app_id'],
                                          artifact_id=manifest['artifact_id'], version=manifest['version'])
            with patch.object(managed_apps.operator, 'lifecycle') as lifecycle:
                with self.assertRaisesRegex(ValueError, 'append-only.*No runtime was stopped'):
                    managed_apps.update_app(runtime, edited, writers_paused=True, side_effects_isolated=True)
                lifecycle.assert_not_called()

    def test_update_runs_the_guarded_steps_and_checks_migrations(self):
        with tempfile.TemporaryDirectory() as temp:
            runtime, package = self.installed_app(Path(temp))
            database = Mock()
            database.can_create_databases.return_value = True
            database.create_database.side_effect = lambda name: Mock(
                url=f'jdbc:postgresql://db.internal:5432/{name}', username='baobab', password='pw')
            steps = Mock()
            with (
                    patch.object(managed_apps.safety, 'postgres_config', return_value=database),
                    patch.object(managed_apps.release, 'validate_runtime'),
                    patch.object(managed_apps.operator, 'lifecycle', steps.lifecycle),
                    patch.object(managed_apps.safety, 'assert_stopped'),
                    patch.object(managed_apps.safety, 'check_library_versions'),
                    patch.object(managed_apps.safety, 'identity', return_value={'fingerprint': 'f', 'epoch': 3}),
                    patch.object(managed_apps.safety, 'prepare', steps.prepare),
                    patch.object(managed_apps.safety, 'rehearse', steps.rehearse),
                    patch.object(managed_apps.safety, 'apply', steps.apply),
                    patch.object(managed_apps.safety, 'accept', steps.accept),
            ):
                managed_apps.update_app(runtime, package, writers_paused=True, side_effects_isolated=True)
            self.assertEqual(['lifecycle', 'prepare', 'rehearse', 'apply', 'accept'],
                             [call[0] for call in steps.mock_calls])
            # False is what makes prepare compare migrations against the installed release.
            self.assertFalse(steps.prepare.call_args.kwargs['new_app_install'])
            contract = json.loads(Path(steps.prepare.call_args.args[1]).read_text())
            self.assertEqual((3, 4, 'additive-only'), (contract['from_epoch'], contract['to_epoch'], contract['policy']))
            database.drop_database.assert_called_once()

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
