import os
import subprocess
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

from baobab_cli.services.maven import resolve_maven_command
from tests.test_local_setup import build_workspace


class MavenBootstrapTest(unittest.TestCase):
    def test_file_activated_example_profile_does_not_duplicate_reactor_module(self):
        from baobab_cli.services.maven import reactor_descriptor
        with tempfile.TemporaryDirectory() as directory:
            workspace=build_workspace(Path(directory))
            example=workspace.apps_dir/'baobab-java-rpa-playwright'
            example.mkdir(parents=True)
            (example/'pom.xml').write_text('<project/>')
            (workspace.root/'pom.xml').write_text('''<project><modules><module>baobab-core</module></modules>
                <profiles><profile><id>rpa-examples</id><activation><file>
                <exists>baobab-apps/baobab-java-rpa-playwright/pom.xml</exists>
                </file></activation><modules><module>baobab-apps/baobab-java-rpa-playwright</module>
                </modules></profile></profiles></project>''')
            with reactor_descriptor(workspace,['baobab-apps/baobab-java-rpa-playwright']) as descriptor:
                self.assertIsNone(descriptor)

    def test_source_app_builds_collect_runtime_libraries(self):
        from baobab_cli.services.maven import build_modules
        with tempfile.TemporaryDirectory() as directory:
            workspace = build_workspace(Path(directory))
            with patch('baobab_cli.services.maven.maven_command_prefix', side_effect=lambda w: ['maven']), \
                    patch('baobab_cli.services.maven.resolve_java', return_value='/jdk/bin/java'), \
                    patch('baobab_cli.services.maven.workspace_java_args', return_value=[]), \
                    patch('baobab_cli.services.maven.reactor_descriptor') as descriptor, \
                    patch('baobab_cli.services.app_dependencies.module_closure', side_effect=lambda w, m: m), \
                    patch('baobab_cli.services.maven.subprocess.run', return_value=subprocess.CompletedProcess([], 0, '', '')) as run:
                descriptor.return_value.__enter__.return_value = None
                stale = workspace.root / 'baobab-apps/baobab-example/target/runtime-lib/spring-core-6.1.21.jar'
                stale.parent.mkdir(parents=True)
                stale.touch()
                build_modules(workspace, ['baobab-apps/baobab-example'])
                self.assertFalse(stale.exists(), 'a library from before a version change is not kept')
                self.assertIn('dependency:copy-dependencies', run.call_args.args[0])
                self.assertIn('-DincludeScope=runtime', run.call_args.args[0])
                build_modules(workspace, ['baobab-server'])
                self.assertNotIn('dependency:copy-dependencies', run.call_args.args[0])

    def test_custom_app_reactor_is_temporary_and_does_not_change_framework_pom(self):
        from baobab_cli.services.maven import reactor_descriptor
        with tempfile.TemporaryDirectory() as directory:
            workspace = build_workspace(Path(directory))
            pom = workspace.root / 'pom.xml'
            pom.write_text('<project><modules><module>baobab-core</module><module>baobab-server</module></modules></project>')
            original = pom.read_bytes()
            with reactor_descriptor(workspace, ['baobab-apps/independent', 'baobab-server']) as descriptor:
                self.assertIsNotNone(descriptor)
                self.assertIn('<module>baobab-apps/independent</module>', descriptor.read_text())
                self.assertEqual(pom.read_bytes(), original)
            self.assertFalse(descriptor.exists())
            with reactor_descriptor(workspace, ['baobab-server']) as descriptor:
                self.assertIsNone(descriptor)

    def test_windows_bootstrap_does_not_inherit_powershell_core_module_path(self):
        with tempfile.TemporaryDirectory() as directory:
            workspace = build_workspace(Path(directory))
            result = subprocess.CompletedProcess([], 0, 'MVN_CMD=C:/maven/bin/mvn.cmd\n', '')
            with patch.dict(os.environ, {'PSModulePath': 'PowerShell7-only', 'BAOBAB_TEST_ENV': 'retained'}), \
                    patch('baobab_cli.services.maven.subprocess.run', return_value=result) as run:
                self.assertEqual(resolve_maven_command(workspace), 'C:/maven/bin/mvn.cmd')
            self.assertNotIn('PSModulePath', run.call_args.kwargs['env'])
            self.assertEqual(run.call_args.kwargs['env']['BAOBAB_TEST_ENV'], 'retained')

    def test_unix_wrapper_needs_no_powershell_bootstrap(self):
        with tempfile.TemporaryDirectory() as directory:
            from dataclasses import replace
            workspace = replace(build_workspace(Path(directory)), maven_wrapper=Path(directory) / 'mvnw')
            with patch('baobab_cli.services.maven.subprocess.run') as run:
                self.assertEqual(resolve_maven_command(workspace), str(workspace.maven_wrapper))
                run.assert_not_called()
