import json
import tempfile
import unittest
import zipfile
from pathlib import Path
from tests.test_app_install import build_workspace, create_app_module
from baobab_cli.services.release import package_compiled_app, install_compiled_app, runtime_workspace, write_bundle, setup_runtime, validate_runtime


class CompiledReleaseTest(unittest.TestCase):
    def fixture(self, root):
        workspace = build_workspace(root / 'dev')
        module = create_app_module(workspace, 'task', 'baobab-task')
        resources = module / 'src/main/resources'
        (module / 'target').mkdir()
        with zipfile.ZipFile(module / 'target/baobab-task-0.1.0.jar', 'w') as jar:
            jar.writestr('com/baobab/task/Task.class', b'compiled')
            for file in resources.rglob('*'):
                if file.is_file(): jar.write(file, file.relative_to(resources).as_posix())
            jar.writestr('baobab/portals/operations/index.html', '<html>production</html>')
            jar.writestr('db/changelog/updates/001.xml', '<databaseChangeLog/>')
        return workspace

    def test_package_and_install_have_no_development_source_or_build_tools(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary); workspace = self.fixture(root)
            package = package_compiled_app(workspace, 'task', root / 'task.zip', build=False)
            with zipfile.ZipFile(package) as archive:
                names = archive.namelist()
                self.assertIn('app.jar', names)
                self.assertFalse(any('/src/' in n or n.endswith(('.ts', '.java')) for n in names))
            runtime = runtime_workspace(root / 'runtime', create=True)
            install_compiled_app(runtime, package)
            deployed = runtime.apps_dir / 'baobab-task'
            self.assertTrue((deployed / 'app.jar').is_file())
            self.assertTrue((deployed / 'baobab/portals/operations/index.html').is_file())
            self.assertTrue((deployed / 'db/changelog/updates/001.xml').is_file())
            self.assertFalse((deployed / 'src').exists())

    def test_output_may_be_a_folder_or_a_zip_file(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary).resolve(); workspace = self.fixture(root)
            named = 'baobab-task-0.1.0.zip'
            (root / 'existing.zip').mkdir()
            for output, expected in ((root / 'dist', root / 'dist' / named),
                                     (root / 'existing.zip', root / 'existing.zip' / named),
                                     (root / 'mine.zip', root / 'mine.zip')):
                self.assertEqual(expected, package_compiled_app(workspace, 'task', output, build=False))
                self.assertTrue(expected.is_file())
            with self.assertRaisesRegex(ValueError, 'already exists'):
                package_compiled_app(workspace, 'task', root / 'dist', build=True)  # Refused before any build.

    def test_tampered_package_is_rejected_without_changing_installed_state(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary); workspace = self.fixture(root)
            package = package_compiled_app(workspace, 'task', root / 'task.zip', build=False)
            with zipfile.ZipFile(package, 'a') as archive: archive.writestr('unexpected.ts', 'source')
            runtime = runtime_workspace(root / 'runtime', create=True)
            before = (runtime.config_dir / 'installed-apps.json').read_bytes()
            with self.assertRaises(ValueError): install_compiled_app(runtime, package)
            self.assertEqual(before, (runtime.config_dir / 'installed-apps.json').read_bytes())

    def test_source_package_is_not_accepted_in_production(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary); runtime = runtime_workspace(root / 'runtime', create=True)
            package = root / 'source.zip'
            with zipfile.ZipFile(package, 'w') as archive: archive.writestr('src/app.java', 'source')
            with self.assertRaises(ValueError): install_compiled_app(runtime, package)

    def test_upgrade_preserves_data_and_previous_artifact(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary); workspace = self.fixture(root)
            package = package_compiled_app(workspace, 'task', root / 'task.zip', build=False)
            runtime = runtime_workspace(root / 'runtime', create=True)
            install_compiled_app(runtime, package)
            data = runtime.files_dir / 'customer.txt'; data.write_text('keep')
            from baobab_cli.services.upgrade_safety import authorized
            with authorized(runtime): install_compiled_app(runtime, package)
            self.assertEqual('keep', data.read_text())
            self.assertEqual(1, len(list((runtime.config_dir / 'releases').glob('*/baobab-task/app.jar'))))

    def test_runtime_must_not_adopt_a_source_workspace(self):
        with tempfile.TemporaryDirectory() as temporary:
            workspace = self.fixture(Path(temporary))
            with self.assertRaises(ValueError): runtime_workspace(workspace.root, create=True)

    def test_server_tamper_and_source_install_are_rejected_before_launch(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            package = write_bundle(root / 'server.zip', 'server', {'server.jar': b'compiled server'})
            runtime = setup_runtime(package, root / 'runtime')
            validate_runtime(runtime)
            (runtime.server_dir / 'server.jar').write_bytes(b'modified')
            with self.assertRaisesRegex(ValueError, 'checksum'): validate_runtime(runtime)
            (runtime.server_dir / 'server.jar').write_bytes(b'compiled server')
            source = runtime.apps_dir / 'source'; (source / 'src').mkdir(parents=True)
            with self.assertRaisesRegex(ValueError, 'source'): validate_runtime(runtime)

    def test_traversal_cannot_escape_production_target(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary); runtime = runtime_workspace(root / 'runtime', create=True)
            package = root / 'malicious.zip'
            with zipfile.ZipFile(package, 'w') as archive:
                archive.writestr('../escape.txt', 'not allowed')
                archive.writestr('release.json', '{}')
            with self.assertRaisesRegex(ValueError, 'Unsafe'): install_compiled_app(runtime, package)
            self.assertFalse((root / 'escape.txt').exists())
