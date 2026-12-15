import tempfile
import unittest
import zipfile
from pathlib import Path
from types import SimpleNamespace

from baobab_cli.services import library_conflicts


class LibraryConflictTest(unittest.TestCase):
    def setUp(self):
        self.root = Path(tempfile.mkdtemp())
        self.workspace = SimpleNamespace(apps_dir=self.root / 'baobab-apps', server_dir=self.root / 'runtime')
        self.workspace.server_dir.mkdir(parents=True)
        with zipfile.ZipFile(self.workspace.server_dir / 'server.jar', 'w') as server:
            server.writestr('BOOT-INF/lib/jackson-databind-2.17.2.jar', b'')
            server.writestr('BOOT-INF/lib/spring-core-6.1.21.jar', b'')
        lib = self.workspace.apps_dir / 'billing' / 'lib'
        lib.mkdir(parents=True)
        (lib / 'commons-text-1.12.0.jar').write_bytes(b'')

    def test_libraries_sharing_a_file_name_in_two_versions_are_both_the_frameworks(self):
        framework = library_conflicts.versions(['jackson-core-2.23.1.jar', 'jackson-core-3.3.1.jar'])
        library_conflicts.check_against_framework(['lib/jackson-core-2.23.1.jar', 'lib/jackson-core-3.3.1.jar'],
                                                  framework, 'crm')
        with self.assertRaisesRegex(ValueError, r'jackson-core 2.20.0 \(the framework ships 2.23.1 and 3.3.1\)'):
            library_conflicts.check_against_framework(['lib/jackson-core-2.20.0.jar'], framework, 'crm')

    def test_reads_names_and_versions_from_maven_file_names(self):
        self.assertEqual(('commons-text', '1.12.0'), library_conflicts.coordinates('lib/commons-text-1.12.0.jar'))
        self.assertEqual(('netty-transport-native-epoll', '4.1.115.Final-linux-x86_64'),
                         library_conflicts.coordinates('netty-transport-native-epoll-4.1.115.Final-linux-x86_64.jar'))
        self.assertIsNone(library_conflicts.coordinates('app.jar'))

    def test_another_version_of_a_framework_library_is_refused(self):
        framework = library_conflicts.framework_libraries(self.workspace)
        with self.assertRaisesRegex(ValueError, r'jackson-databind 2\.15\.0 \(the framework ships 2\.17\.2\)'):
            library_conflicts.check_against_framework(['lib/jackson-databind-2.15.0.jar'], framework, 'crm')
        library_conflicts.check_against_framework(['lib/jackson-databind-2.17.2.jar', 'lib/okhttp-4.12.0.jar'],
                                                  framework, 'crm')

    def test_versions_that_clash_with_an_installed_app_are_refused(self):
        installed = library_conflicts.installed_libraries(self.workspace)
        with self.assertRaisesRegex(ValueError, r'commons-text 1\.10\.0 \(app billing ships 1\.12\.0\)'):
            library_conflicts.check_against_apps(['lib/commons-text-1.10.0.jar'], installed, 'crm')
        library_conflicts.check_against_apps(['lib/commons-text-1.12.0.jar'], installed, 'crm')

    def test_an_upgrade_is_not_compared_with_its_own_previous_libraries(self):
        installed = library_conflicts.installed_libraries(self.workspace, excluding={'billing'})
        library_conflicts.check_against_apps(['lib/commons-text-1.13.0.jar'], installed, 'billing')


if __name__ == '__main__':
    unittest.main()
