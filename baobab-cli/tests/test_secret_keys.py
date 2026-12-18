import base64
import json
import os
import tempfile
import unittest
import zipfile
from pathlib import Path
from unittest import mock

from baobab_cli.services import secret_keys

# The integration test key; the server reports this id for it.
SERVER_KEY = 'AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8='


def key(fill: int) -> str:
    return base64.b64encode(bytes([fill]) * 32).decode('ascii')


def put(root: Path, name: str, material: str) -> None:
    folder = secret_keys.key_dir(root)
    folder.mkdir(parents=True, exist_ok=True)
    path = folder / name
    path.write_text(material + '\n')
    path.chmod(0o600)


@mock.patch.dict(os.environ, {secret_keys.ENVIRONMENT_VARIABLE: ''})
class KeyFolderTest(unittest.TestCase):
    def test_key_id_matches_the_server(self):
        self.assertEqual('630dcd2966c43366', secret_keys.key_id(SERVER_KEY))

    def test_keyring_lists_the_current_key_first_and_refuses_readable_files(self):
        with tempfile.TemporaryDirectory() as root:
            put(Path(root), 'aaaaaaaaaaaaaaaa.key', key(1))
            put(Path(root), 'site.key', key(2))
            self.assertEqual([secret_keys.key_id(key(2)), secret_keys.key_id(key(1))], list(secret_keys.keyring(Path(root))))
            self.assertEqual(secret_keys.key_id(key(2)), secret_keys.current_id(Path(root)))
            if os.name != 'nt':
                (secret_keys.key_dir(Path(root)) / 'site.key').chmod(0o644)
                with self.assertRaisesRegex(ValueError, 'chmod 600'):
                    secret_keys.keyring(Path(root))

    def test_install_makes_the_data_key_current_and_keeps_the_replaced_one(self):
        with tempfile.TemporaryDirectory() as root:
            put(Path(root), 'site.key', key(1))
            restored = {secret_keys.key_id(key(2)): key(2)}
            secret_keys.install(Path(root), restored, secret_keys.key_id(key(2)))
            self.assertEqual(secret_keys.key_id(key(2)), secret_keys.current_id(Path(root)))
            self.assertIn(secret_keys.key_id(key(1)), secret_keys.keyring(Path(root)))
            if os.name != 'nt':
                for path in secret_keys.key_dir(Path(root)).glob('*.key'):
                    self.assertEqual(0o600, path.stat().st_mode & 0o777)
            secret_keys.install(Path(root), restored, secret_keys.key_id(key(2)))
            self.assertEqual(2, len(secret_keys.keyring(Path(root))))

    def test_data_this_site_could_not_read_is_refused_before_anything_changes(self):
        with tempfile.TemporaryDirectory() as root:
            put(Path(root), 'site.key', key(1))
            with self.assertRaisesRegex(ValueError, 'nothing was changed'):
                secret_keys.install(Path(root), {}, '0123456789abcdef')
            with self.assertRaisesRegex(ValueError, 'does not match'):
                secret_keys.install(Path(root), {'0123456789abcdef': key(3)}, None)
            with self.assertRaisesRegex(ValueError, secret_keys.ENVIRONMENT_VARIABLE):
                secret_keys.install(Path(root), {secret_keys.key_id(key(2)): key(2)}, secret_keys.key_id(key(2)),
                                    {secret_keys.ENVIRONMENT_VARIABLE: key(4)})
            self.assertEqual([secret_keys.key_id(key(1))], list(secret_keys.keyring(Path(root))))

    def test_an_environment_key_is_current_and_never_written(self):
        with tempfile.TemporaryDirectory() as root, mock.patch.dict(os.environ, {secret_keys.ENVIRONMENT_VARIABLE: SERVER_KEY}):
            self.assertEqual('630dcd2966c43366', secret_keys.current_id(Path(root)))
            secret_keys.install(Path(root), {}, '630dcd2966c43366')
            self.assertEqual({}, secret_keys.keyring(Path(root)))

    def test_copy_keeps_names_and_owner_only_permissions(self):
        with tempfile.TemporaryDirectory() as source, tempfile.TemporaryDirectory() as target:
            put(Path(source), 'site.key', key(1))
            put(Path(source), 'aaaaaaaaaaaaaaaa.key', key(2))
            self.assertEqual(2, len(secret_keys.copy(Path(source), Path(target))))
            self.assertEqual(secret_keys.keyring(Path(source)), secret_keys.keyring(Path(target)))
            self.assertEqual(secret_keys.current_id(Path(source)), secret_keys.current_id(Path(target)))


@mock.patch.dict(os.environ, {secret_keys.ENVIRONMENT_VARIABLE: ''})
class BackupKeyTest(unittest.TestCase):
    def test_a_clone_backup_restores_with_its_keys_on_another_site(self):
        from tests.test_local_setup import build_workspace
        from baobab_cli.services import backup_service
        from baobab_cli.services.database_config import DatabaseConfig
        config = DatabaseConfig('jdbc:h2:file:./.baobab/h2/baobab', 'sa', '')
        with tempfile.TemporaryDirectory() as old, tempfile.TemporaryDirectory() as new:
            source, target = build_workspace(Path(old)), build_workspace(Path(new))
            put(source.root, 'site.key', key(1))
            put(target.root, 'site.key', key(2))
            with mock.patch.object(backup_service, 'export_h2_database', side_effect=lambda _, path: path.write_text('SELECT 1;')):
                archive = backup_service.backup_snapshot(source, config).output_file
            if os.name != 'nt':
                self.assertEqual(0o600, archive.stat().st_mode & 0o777)
            self.assertEqual(secret_keys.keyring(source.root), backup_service.archive_keys(archive))
            self.assertIn(secret_keys.key_id(key(1)), ' '.join(backup_service.verify_archive(target, archive)))

            with mock.patch.object(backup_service, 'restore_h2_database',
                                   side_effect=lambda _, script: (script.parent / 'restored.mv.db').write_text('new')):
                backup_service.restore_snapshot(target, config, archive)
            self.assertEqual(secret_keys.key_id(key(1)), secret_keys.current_id(target.root))
            self.assertIn(secret_keys.key_id(key(2)), secret_keys.keyring(target.root))

    def test_a_backup_without_the_key_it_needs_changes_nothing(self):
        from tests.test_local_setup import build_workspace
        from baobab_cli.services import backup_service
        from baobab_cli.services.database_config import DatabaseConfig
        with tempfile.TemporaryDirectory() as directory:
            workspace = build_workspace(Path(directory))
            archive = workspace.backups_dir / 'snapshot.zip'
            with zipfile.ZipFile(archive, 'w') as output:
                output.writestr('snapshot.sql', 'SELECT 1;')
                output.writestr('snapshot.json', json.dumps({'scope': 'baobab-snapshot', 'secret_key_id': '0123456789abcdef'}))
            with self.assertRaisesRegex(ValueError, '0123456789abcdef'):
                backup_service.verify_archive(workspace, archive)
            config = DatabaseConfig('jdbc:postgresql://localhost/operations', 'operator', 'secret')
            with mock.patch.object(backup_service, 'run_psql') as restore, self.assertRaisesRegex(ValueError, 'nothing was changed'):
                backup_service.restore_snapshot(workspace, config, archive)
            restore.assert_not_called()

    def test_runtime_snapshots_carry_the_key_folder(self):
        from baobab_cli.services import managed_apps, upgrade_safety
        with tempfile.TemporaryDirectory() as source, tempfile.TemporaryDirectory() as snapshot:
            put(Path(source), 'site.key', key(1))
            self.assertNotIn('.baobab/keys/site.key', upgrade_safety.inventory(Path(source)))
            carried = secret_keys.copy(Path(source), Path(snapshot) / 'runtime')
            report = {'secret_key_id': secret_keys.key_id(key(1)), 'secret_keys': carried}
            managed_apps.check_snapshot_keys(Path(snapshot), report)
            (secret_keys.key_dir(Path(snapshot) / 'runtime') / 'site.key').unlink()
            with self.assertRaisesRegex(ValueError, 'missing'):
                managed_apps.check_snapshot_keys(Path(snapshot), report)


if __name__ == '__main__':
    unittest.main()
