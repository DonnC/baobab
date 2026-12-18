import json
import tempfile
import unittest
import zipfile
from pathlib import Path
from unittest.mock import patch

from baobab_cli.services import app_dependencies as deps, managed_apps, release
from baobab_cli.services.app_install import install_app_from_path, uninstall_app
from baobab_cli.services.app_scaffold import scaffold_app
from baobab_cli.services.installed_apps_state import load_installed_apps_state
from tests.test_app_install import build_workspace, create_app_module


def manifest(app_id, version='0.2.0', dependencies=()):
    return {'app_id': app_id, 'artifact_id': 'baobab-' + app_id, 'version': version,
            'dependencies': ['baobab-core', *dependencies]}


def set_dependencies(module, dependencies, version='0.1.0'):
    path = module / 'src/main/resources/baobab-app.json'
    payload = json.loads(path.read_text())
    payload.update(dependencies=['baobab-core', *dependencies], version=version)
    path.write_text(json.dumps(payload))


def compiled_app(workspace, app_id, dependencies=(), version='0.1.0', libs=()):
    module = create_app_module(workspace, app_id, 'baobab-' + app_id)
    set_dependencies(module, dependencies, version)
    resources = module / 'src/main/resources'
    (module / 'target/runtime-lib').mkdir(parents=True)
    for lib in libs: (module / 'target/runtime-lib' / lib).write_bytes(b'jar')
    with zipfile.ZipFile(module / f'target/baobab-{app_id}-{version}.jar', 'w') as jar:
        jar.write(resources / 'baobab-app.json', 'baobab-app.json')
    return module


class DependencySpecTest(unittest.TestCase):
    def test_versions_compare_numerically_and_snapshots_sort_first(self):
        self.assertLess(deps.version_key('0.9.0'), deps.version_key('0.10.0'))
        self.assertEqual(deps.version_key('1.0'), deps.version_key('1.0.0'))
        self.assertLess(deps.version_key('1.0.0-SNAPSHOT'), deps.version_key('1.0.0'))

    def test_constraints(self):
        requirement = deps.parse('customer >=0.2.0,<1.0.0')
        self.assertEqual('customer', requirement.app)
        self.assertTrue(deps.satisfies('0.10.1', requirement))
        self.assertFalse(deps.satisfies('1.0.0', requirement))
        self.assertTrue(deps.satisfies('1.4.2', deps.parse('messaging 1.4.2')))
        with self.assertRaises(ValueError): deps.parse('>=1.0')
        with self.assertRaises(ValueError): deps.parse('customer >=latest')

    def test_unmet_reports_missing_wrong_version_and_self(self):
        problems = deps.unmet([manifest('customer', '0.1.0'), manifest('loans', dependencies=['customer >=0.2']),
                               manifest('sms', dependencies=['messaging']), manifest('loop', dependencies=['loop'])])
        self.assertEqual(['loans requires customer >=0.2 (installed 0.1.0)',
                          'sms requires messaging (not installed or disabled)',
                          'loop cannot depend on itself'], problems)

    def test_framework_and_artifact_ids_are_accepted(self):
        self.assertEqual([], deps.unmet([manifest('customer'), manifest('loans', dependencies=['baobab-customer'])]))

    def test_upgrading_together_checks_final_set(self):
        current = [manifest('customer', '1.0.0'), manifest('loans', dependencies=['customer <2'])]
        upgraded = deps.resulting_set(current, add=[manifest('customer', '2.0.0'),
                                                    manifest('loans', '0.3.0', ['customer >=2'])])
        self.assertEqual([], deps.unmet(upgraded))
        self.assertTrue(deps.unmet(deps.resulting_set(current, add=[manifest('customer', '2.0.0')])))


class SourceWorkspaceDependencyTest(unittest.TestCase):
    def test_install_refuses_missing_dependency_and_registers_nothing(self):
        with tempfile.TemporaryDirectory() as temp:
            workspace = build_workspace(Path(temp) / 'ws')
            outside = build_workspace(Path(temp) / 'other')
            loans = create_app_module(outside, 'loans', 'baobab-loans')
            set_dependencies(loans, ['customer >=0.2.0'])
            with self.assertRaisesRegex(ValueError, 'loans requires customer >=0.2.0'):
                install_app_from_path(workspace, str(loans))
            self.assertFalse((workspace.apps_dir / 'baobab-loans').exists())
            self.assertNotIn('loans', [a.app_id for a in load_installed_apps_state(workspace).apps])

    def test_uninstall_refuses_while_dependents_are_enabled(self):
        with tempfile.TemporaryDirectory() as temp:
            workspace = build_workspace(Path(temp))
            install_app_from_path(workspace, str(create_app_module(workspace, 'customer', 'baobab-customer')))
            loans = create_app_module(workspace, 'loans', 'baobab-loans')
            set_dependencies(loans, ['customer'])
            install_app_from_path(workspace, str(loans))
            with self.assertRaisesRegex(ValueError, 'loans requires customer'):
                uninstall_app(workspace, 'customer')
            uninstall_app(workspace, 'loans')
            uninstall_app(workspace, 'customer')

    def test_build_closure_adds_dependency_modules(self):
        with tempfile.TemporaryDirectory() as temp:
            workspace = build_workspace(Path(temp))
            create_app_module(workspace, 'customer', 'baobab-customer')
            set_dependencies(create_app_module(workspace, 'loans', 'baobab-loans'), ['customer'])
            self.assertEqual(['baobab-apps/baobab-loans', 'baobab-server', 'baobab-apps/baobab-customer'],
                             deps.module_closure(workspace, ['baobab-apps/baobab-loans', 'baobab-server']))

    def test_scaffold_declares_manifest_and_provided_maven_dependency(self):
        with tempfile.TemporaryDirectory() as temp:
            workspace = build_workspace(Path(temp))
            customer = create_app_module(workspace, 'customer', 'baobab-customer')
            (customer / 'pom.xml').write_text('<project xmlns="http://maven.apache.org/POM/4.0.0"><parent>'
                                              '<version>0.1.0-SNAPSHOT</version></parent></project>')
            created = scaffold_app(workspace, 'Loans', 'test', 'com.example.loans', depends_on=['customer'], author='Ada Lovelace', author_email='ada@example.com')
            payload = json.loads((created.module_dir / 'src/main/resources/baobab-app.json').read_text())
            self.assertEqual(['baobab-core', 'customer >=0.1.0'], payload['dependencies'])
            pom = (created.module_dir / 'pom.xml').read_text()
            self.assertIn('<artifactId>baobab-customer</artifactId>\n            <version>0.1.0-SNAPSHOT</version>\n'
                          '            <scope>provided</scope>', pom)
            # Apps may add their own REST controllers.
            self.assertIn('<artifactId>spring-web</artifactId>\n            <scope>provided</scope>', pom)
            with self.assertRaisesRegex(ValueError, 'must be in'):
                scaffold_app(workspace, 'Sms', 'test', 'com.example.sms', depends_on=['messaging'], author='Ada Lovelace', author_email='ada@example.com')


class CompiledRuntimeDependencyTest(unittest.TestCase):
    def runtime(self, root):
        return release.setup_runtime(release.write_bundle(root / 'server.zip', 'server', {'server.jar': b'fixture'}),
                                     root / 'runtime')

    def test_package_leaves_dependency_app_jars_to_their_own_release(self):
        with tempfile.TemporaryDirectory() as temp:
            workspace = build_workspace(Path(temp) / 'dev')
            (workspace.server_dir / 'target').mkdir()
            with zipfile.ZipFile(workspace.server_dir / 'target/baobab-server-0.1.0.jar', 'w') as server:
                server.writestr('BOOT-INF/lib/baobab-core-0.1.0.jar', b'jar')
            compiled_app(workspace, 'customer')
            compiled_app(workspace, 'loans', ['customer'],
                         libs=['baobab-customer-0.1.0.jar', 'baobab-customer-extras-1.0.jar', 'gson-2.10.jar'])
            package = release.package_compiled_app(workspace, 'loans', Path(temp) / 'loans.zip', build=False)
            with zipfile.ZipFile(package) as archive:
                libs = sorted(n for n in archive.namelist() if n.startswith('lib/'))
            self.assertEqual(['lib/baobab-customer-extras-1.0.jar', 'lib/gson-2.10.jar'], libs)

    def test_install_refuses_before_stopping_and_enable_and_deactivate_respect_dependents(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            workspace = build_workspace(root / 'dev')
            compiled_app(workspace, 'customer', version='0.1.0')
            compiled_app(workspace, 'loans', ['customer >=0.1.0'])
            customer = release.package_compiled_app(workspace, 'customer', root / 'customer.zip', build=False)
            loans = release.package_compiled_app(workspace, 'loans', root / 'loans.zip', build=False)
            runtime = self.runtime(root)
            with patch.object(managed_apps.operator, 'lifecycle') as lifecycle:
                with self.assertRaisesRegex(ValueError, 'loans requires customer >=0.1.0.*No runtime was stopped'):
                    managed_apps.install_new(runtime, loans)
                lifecycle.assert_not_called()
            release.install_compiled_app(runtime, customer)
            release.install_compiled_app(runtime, loans)
            with self.assertRaisesRegex(ValueError, 'Uninstall the apps that depend on it first'):
                managed_apps.deactivate(runtime, 'customer')
            managed_apps.uninstall_installed_app(runtime, 'loans')
            managed_apps.uninstall_installed_app(runtime, 'customer')
            with self.assertRaisesRegex(ValueError, 'Enable the required apps first'):
                managed_apps.enable(runtime, 'loans')


if __name__ == '__main__':
    unittest.main()
