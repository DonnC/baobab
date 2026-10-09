import os
import subprocess
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

from baobab_cli.services.maven import resolve_maven_command
from tests.test_local_setup import build_workspace


class MavenBootstrapTest(unittest.TestCase):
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
