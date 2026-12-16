import tempfile
import unittest
import zipfile
from pathlib import Path
from tests.test_local_setup import build_workspace
from baobab_cli.services.app_classpath import server_launch_arguments
from baobab_cli.services.installed_apps_state import upsert_installed_app, uninstall_installed_app


class AppClasspathTest(unittest.TestCase):
    def workspace(self, root):
        workspace = build_workspace(root)
        jar = workspace.server_dir / 'target/baobab-server-0.1.jar'
        jar.parent.mkdir(parents=True, exist_ok=True)
        with zipfile.ZipFile(jar, 'w') as archive:
            archive.writestr('BOOT-INF/lib/slf4j-api-2.0.17.jar', b'fixture')
        return workspace, jar

    def test_enabled_source_and_release_libraries_are_visible_to_boot_without_framework_duplicates(self):
        with tempfile.TemporaryDirectory() as directory:
            workspace, jar = self.workspace(Path(directory))
            for artifact, location in [('baobab-native', 'target/runtime-lib'), ('baobab-other', 'lib')]:
                upsert_installed_app(workspace, artifact, artifact)
                libraries = workspace.apps_dir / artifact / location
                libraries.mkdir(parents=True)
                (libraries / 'gson-2.10.1.jar').touch()
                (libraries / 'slf4j-api-2.0.17.jar').touch()
            args = server_launch_arguments(workspace, jar)
            self.assertEqual('org.springframework.boot.loader.launch.PropertiesLauncher', args[-1])
            self.assertEqual(1, args[1].count('gson-2.10.1.jar'))
            self.assertNotIn('slf4j', args[1])
            uninstall_installed_app(workspace, 'baobab-native')
            uninstall_installed_app(workspace, 'baobab-other')
            self.assertEqual(['-XX:+UseCompactObjectHeaders', '-jar', str(jar)], server_launch_arguments(workspace, jar))

    def test_conflicting_library_versions_fail_before_start(self):
        with tempfile.TemporaryDirectory() as directory:
            workspace, jar = self.workspace(Path(directory))
            upsert_installed_app(workspace, 'native', 'baobab-native')
            libraries = workspace.apps_dir / 'baobab-native/lib'
            libraries.mkdir(parents=True)
            (libraries / 'slf4j-api-1.7.36.jar').touch()
            with self.assertRaises(ValueError): server_launch_arguments(workspace, jar)
