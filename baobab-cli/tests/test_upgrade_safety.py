import copy
import json
from pathlib import Path
import tempfile
import unittest
import shutil
from unittest.mock import Mock, patch

from baobab_cli.services import upgrade_safety as upgrade
from baobab_cli.services import release


class UpgradeSafetyTest(unittest.TestCase):
    def test_rehearsal_recreates_empty_app_tree_without_controlling_source_service(self):
        with tempfile.TemporaryDirectory() as temp:
            runtime, output, baseline = self.snapshot_fixture(Path(temp))
            for root in (runtime.root, output / 'runtime'):
                upgrade.save_json(root / '.baobab/operator.json', {'manager': 'systemd', 'service': 'baobab.service', 'port': 8081, 'context_path': '/baobab', 'service_sudo': True})
                (root / '.baobab/production.properties').write_text('spring.datasource.url=jdbc:postgresql://localhost/source\n')
            (output / 'runtime/baobab-apps').rmdir()
            report = json.loads((output / 'upgrade.json').read_text())
            report.update(phase='prepared', source_files=upgrade.inventory(runtime.root))
            upgrade.save_json(output / 'upgrade.json', report)
            database = Mock(); database.url = 'jdbc:postgresql://localhost/source'
            database.capture.return_value = baseline
            def install(stage, *_):
                from baobab_cli.services import operator
                self.assertTrue(stage.apps_dir.is_dir())
                self.assertEqual('cli', operator.settings(stage)['manager'])
                self.assertFalse(operator.settings(stage)['service_sudo'])
            with patch.object(upgrade, 'postgres_config', return_value=database), patch('baobab_cli.services.upgrade_postgres.Postgres', return_value=database), patch.object(upgrade, 'install_candidates', side_effect=install), patch.object(upgrade, 'run_candidate'):
                upgrade.rehearse(output, 'jdbc:postgresql://localhost/baobab_rehearsal_test', 'test', 'fixture', True)
            self.assertEqual('rehearsed', upgrade.load_snapshot(output)['phase'])
            from baobab_cli.services import operator
            self.assertEqual('systemd', operator.settings(runtime)['manager'])
            self.assertTrue(operator.settings(runtime)['service_sudo'])

    def test_first_app_sql_is_only_accepted_for_explicit_new_app_rehearsal(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            runtime = release.setup_runtime(release.write_bundle(root / 'server.zip', 'server', {'server.jar': b'fixture'}), root / 'runtime')
            package = release.write_bundle(root / 'app.zip', 'app',
                {'db/changelog/001.xml': b'<databaseChangeLog><changeSet id="new" author="test"><sql>CREATE TABLE new_app(id INT)</sql></changeSet></databaseChangeLog>'},
                artifact_id='example', app_id='example', version='1')
            identity = upgrade.identity(runtime)
            contract = root / 'contract.json'
            upgrade.save_json(contract, {'format': upgrade.FORMAT, 'policy': 'additive-only', 'side_effects': 'isolated',
                'source': identity['fingerprint'], 'from_epoch': 0, 'to_epoch': 1,
                'targets': [{'kind': 'app', 'sha256': upgrade.digest(package.read_bytes())}]})
            database = Mock(spec=['url', 'capture', 'dump', 'assert_no_other_clients']); database.url = 'jdbc:postgresql://localhost/source'
            database.capture.return_value = self.fixture()
            database.dump.side_effect = lambda path: path.write_bytes(b'disposable-dump')
            with patch.object(upgrade, 'postgres_config', return_value=database):
                with self.assertRaisesRegex(ValueError, 'migration operation'):
                    upgrade.prepare(runtime, contract, [package], root / 'blocked', True)
                upgrade.prepare(runtime, contract, [package], root / 'new-app', True, new_app_install=True)
                self.assertEqual('prepared', upgrade.load_snapshot(root / 'new-app')['phase'])
                # apply compares this with the live identity; anything else refuses every apply.
                self.assertEqual(identity, upgrade.load_snapshot(root / 'new-app')['source_identity'])
                from baobab_cli.services.installed_apps_state import upsert_installed_app
                upsert_installed_app(runtime, 'example', 'example')
                with self.assertRaisesRegex(ValueError, 'new app'):
                    upgrade.prepare(runtime, contract, [package], root / 'replacement', True, new_app_install=True)

    def snapshot_fixture(self, root):
        package = release.write_bundle(root / 'old.zip', 'server', {'server.jar': b'old'})
        runtime = release.setup_runtime(package, root / 'runtime')
        candidate = release.write_bundle(root / 'new.zip', 'server', {'server.jar': b'new'})
        output = root / 'snapshot'; output.mkdir()
        shutil.copytree(runtime.root, output / 'runtime')
        shutil.copy2(candidate, output / 'candidate-0-server.zip')
        (output / 'database.dump').write_bytes(b'matched-dump')
        baseline = self.fixture()
        report = {'format': upgrade.FORMAT, 'run_id': 'fixture', 'phase': 'rehearsed',
                  'source_root': str(runtime.root), 'source_database_url': 'jdbc:postgresql://localhost/source',
                  'source_identity': upgrade.identity(runtime), 'source_files': upgrade.inventory(runtime.root),
                  'baseline': baseline, 'packages': ['candidate-0-server.zip'],
                  'dump_sha256': upgrade.digest(b'matched-dump'),
                  'contract': {'to_epoch': 1, 'targets': [{'kind': 'server', 'sha256': upgrade.digest(candidate.read_bytes())}]}}
        upgrade.save_json(output / 'upgrade.json', report)
        return runtime, output, baseline

    def test_failed_apply_retains_maintenance_and_requires_recovery(self):
        with tempfile.TemporaryDirectory() as tmp:
            runtime, output, baseline = self.snapshot_fixture(Path(tmp))
            database = Mock(spec=['capture', 'assert_no_other_clients']); database.capture.return_value = baseline
            with patch.object(upgrade, 'postgres_config', return_value=database), patch.object(upgrade, 'install_candidates', side_effect=ValueError('injected failure')):
                with self.assertRaisesRegex(ValueError, 'injected failure'): upgrade.apply(runtime, output, True)
            self.assertEqual(json.loads((output / 'upgrade.json').read_text())['phase'], 'apply-failed')
            self.assertEqual(json.loads((runtime.state_dir / 'upgrade-maintenance.json').read_text())['phase'], 'failed')
            with self.assertRaisesRegex(ValueError, 'maintenance'): upgrade.require_start_allowed(runtime)
            self.assertFalse((runtime.state_dir / 'upgrade-epoch.json').exists())

    def test_failed_managed_restart_never_opens_maintenance_gate(self):
        with tempfile.TemporaryDirectory() as tmp:
            runtime, output, baseline = self.snapshot_fixture(Path(tmp))
            report = upgrade.load_snapshot(output)
            report.update(phase='verified', candidate_identity=upgrade.identity(runtime))
            upgrade.save_json(output / 'upgrade.json', report)
            maintenance = runtime.state_dir / 'upgrade-maintenance.json'
            upgrade.save_json(maintenance, {'phase': 'verified', 'run_id': report['run_id']})
            database = Mock(spec=['capture', 'assert_no_other_clients']); database.capture.return_value = baseline
            with patch.object(upgrade, 'postgres_config', return_value=database), patch('baobab_cli.services.operator.lifecycle', side_effect=[ValueError('boot failure'), None]) as lifecycle:
                with self.assertRaisesRegex(ValueError, 'boot failure'): upgrade.accept(runtime, output, True)
            self.assertEqual(lifecycle.call_args_list[-1].args[1], 'stop')
            self.assertEqual(json.loads(maintenance.read_text())['phase'], 'failed')
            self.assertEqual(json.loads((output / 'upgrade.json').read_text())['phase'], 'accept-failed')

    def test_recovery_does_not_need_original_runtime_or_overwrite_source(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            runtime, output, baseline = self.snapshot_fixture(root)
            # Original becomes unavailable; preserve it under another name, never delete data.
            runtime.root.rename(root / 'unavailable-original')
            database = Mock(); database.capture.return_value = baseline
            target = root / 'recovered'
            with patch('baobab_cli.services.upgrade_postgres.Postgres', return_value=database):
                upgrade.restore(output, target, 'jdbc:postgresql://localhost/baobab_recovery_fixture', 'baobab', 'private')
            database.restore_empty.assert_called_once_with(output / 'database.dump')
            self.assertEqual((target / 'runtime/server.jar').read_bytes(), b'old')
            self.assertFalse((target / '.baobab/state/engine.json').exists())
            self.assertEqual((root / 'unavailable-original/runtime/server.jar').read_bytes(), b'old')

    def fixture(self):
        return {'tables': {'public.tabUser': {'columns': {'id': {'type': 'uuid'}, 'tenant_id': {'type': 'text'}},
                'constraints': ['PRIMARY KEY (id)'], 'rows': {'abc': 2, 'def': 1}}}}

    def test_additive_rows_columns_and_tables_pass(self):
        before = self.fixture(); after = copy.deepcopy(before)
        after['tables']['public.tabUser']['columns']['metadata'] = {'type': 'jsonb'}
        after['tables']['public.tabUser']['rows']['new'] = 1
        after['tables']['public.new'] = {'columns': {}, 'constraints': [], 'rows': {}}
        upgrade.assert_preserved(before, after)

    def test_framework_naming_counters_may_only_advance_without_losing_scopes(self):
        before = self.fixture()
        before['tables']['public.tabUser']['counters'] = {'scope-hash': 3}
        after = copy.deepcopy(before)
        after['tables']['public.tabUser']['counters']['scope-hash'] = 4
        upgrade.assert_preserved(before, after)
        for counters in ({}, {'scope-hash': 2}):
            after['tables']['public.tabUser']['counters'] = counters
            with self.assertRaisesRegex(ValueError, 'counter'):
                upgrade.assert_preserved(before, after)

    def test_missing_row_duplicate_column_type_or_constraint_fails(self):
        for mutation in ('row', 'duplicate', 'table', 'column', 'type', 'constraint'):
            before = self.fixture(); after = copy.deepcopy(before)
            table = after['tables']['public.tabUser']
            if mutation == 'row': del table['rows']['def']
            if mutation == 'duplicate': table['rows']['abc'] = 1
            if mutation == 'table': del after['tables']['public.tabUser']
            if mutation == 'column': del table['columns']['tenant_id']
            if mutation == 'type': table['columns']['id']['type'] = 'varchar'
            if mutation == 'constraint': table['constraints'] = []
            with self.subTest(mutation=mutation), self.assertRaises(ValueError):
                upgrade.assert_preserved(before, after)

    def test_current_identity_binds_all_installed_apps(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            package = release.write_bundle(root / 'server.zip', 'server', {'server.jar': b'old'})
            runtime = release.setup_runtime(package, root / 'runtime')
            before = upgrade.identity(runtime)
            module = runtime.apps_dir / 'sample'; module.mkdir()
            (module / 'release.json').write_text(json.dumps({'sha256': {'app.jar': 'one'}}))
            self.assertNotEqual(before['fingerprint'], upgrade.identity(runtime)['fingerprint'])

    def test_unguarded_existing_server_update_fails_without_mutation(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            old = release.write_bundle(root / 'old.zip', 'server', {'server.jar': b'old'})
            new = release.write_bundle(root / 'new.zip', 'server', {'server.jar': b'new'})
            runtime = release.setup_runtime(old, root / 'runtime')
            with self.assertRaisesRegex(ValueError, 'guarded upgrade'):
                release.setup_runtime(new, runtime.root)
            self.assertEqual((runtime.server_dir / 'server.jar').read_bytes(), b'old')

    def test_contract_rejects_version_leaps_downgrades_and_wrong_source(self):
        current = {'fingerprint': 'source', 'epoch': 3}
        good = {'format': upgrade.FORMAT, 'source': 'source', 'from_epoch': 3, 'to_epoch': 4,
                'policy': 'additive-only', 'side_effects': 'isolated', 'targets': [{'sha256': 'a' * 64, 'kind': 'server'}]}
        upgrade.validate_contract(good, current)
        for key, value in [('to_epoch', 5), ('to_epoch', 2), ('source', 'other'), ('policy', 'destructive')]:
            bad = dict(good, **{key: value})
            with self.subTest(key=key, value=value), self.assertRaises(ValueError):
                upgrade.validate_contract(bad, current)

    def test_historical_migration_rewrite_and_new_destructive_sql_rejected(self):
        old = {'db/changelog/001.xml': b'<databaseChangeLog/>'}
        upgrade.check_migrations(old, dict(old, **{'db/changelog/002.xml': b'<addColumn tableName="x"/>'}))
        for new in ({'db/changelog/001.xml': b'changed'}, {},
                    dict(old, **{'db/changelog/002.xml': b'<dropTable tableName="x"/>'}),
                    dict(old, **{'db/changelog/002.sql': b'TRUNCATE x'})):
            with self.assertRaises(ValueError): upgrade.check_migrations(old, new)

    def test_unknown_or_non_xml_new_migrations_fail_closed(self):
        for name, value in [('new.xml', b'<executeCommand executable="sh"/>'),
                            ('new.xml', b'<truncateTable tableName="x"/>'),
                            ('new.yaml', b'databaseChangeLog: [{sql: "DELETE FROM x"}]'),
                            ('new.xml', b'<include file="https://example.invalid/migration.xml"/>')]:
            with self.subTest(value=value), self.assertRaises(ValueError):
                upgrade.check_migrations({}, {'db/changelog/' + name: value})

    def test_pending_upgrade_blocks_normal_start(self):
        with tempfile.TemporaryDirectory() as tmp:
            runtime = release.runtime_workspace(Path(tmp) / 'runtime', create=True)
            upgrade.save_json(runtime.state_dir / 'upgrade-maintenance.json', {'phase': 'failed'})
            with self.assertRaisesRegex(ValueError, 'maintenance'):
                upgrade.require_start_allowed(runtime)

    def test_new_app_cannot_bypass_guard_with_spaced_db_properties_or_used_runtime(self):
        with tempfile.TemporaryDirectory() as tmp:
            runtime = release.runtime_workspace(Path(tmp) / 'runtime', create=True)
            for properties in ('spring.datasource.url = jdbc:postgresql://host/data',
                               'baobab.datasource.url: jdbc:h2:file:data'):
                (runtime.config_dir / 'production.properties').write_text(properties)
                with self.subTest(properties=properties), self.assertRaisesRegex(ValueError, 'guarded upgrade'):
                    upgrade.require_app_install_allowed(runtime, 'new-app')
            (runtime.config_dir / 'production.properties').write_text('')
            upgrade.save_json(runtime.state_dir / 'runtime-initialized.json', {'started': True})
            with self.assertRaisesRegex(ValueError, 'guarded upgrade'):
                upgrade.require_app_install_allowed(runtime, 'new-app')

    def test_managed_start_uses_target_secrets_not_original_wrapper_environment(self):
        with tempfile.TemporaryDirectory() as tmp:
            runtime = release.runtime_workspace(Path(tmp) / 'runtime', create=True)
            upgrade.save_json(runtime.config_dir / 'config/secrets.json', {'BAOBAB_DB_PASSWORD': 'target-private'})
            with patch.dict('os.environ', {'BAOBAB_DB_PASSWORD': 'original-private'}):
                environment = release.runtime_environment(runtime)
            self.assertEqual(environment['BAOBAB_DB_PASSWORD'], 'target-private')
            upgrade.save_json(runtime.config_dir / 'config/secrets.json', {'BAOBAB_DB_PASSWORD': {'invalid': 'value'}})
            with self.assertRaisesRegex(ValueError, 'Invalid managed secrets'):
                release.runtime_environment(runtime)

    def test_production_db_and_nonempty_scratch_are_never_reused(self):
        for source, target in [('jdbc:postgresql://host/prod', 'jdbc:postgresql://other/prod'),
                               ('jdbc:postgresql://host/prod', 'jdbc:postgresql://host/customer')]:
            with self.assertRaises(ValueError): upgrade.validate_scratch_url(source, target)
        upgrade.validate_scratch_url('jdbc:postgresql://host/prod', 'jdbc:postgresql://host/baobab_rehearsal_abc')
