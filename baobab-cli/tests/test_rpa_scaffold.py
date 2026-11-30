import ast
import json
import tempfile
import unittest
from pathlib import Path
from baobab_cli.services.app_scaffold import scaffold_app
from baobab_cli.services.rpa_scaffold import sdk_sources
from tests.test_app_install import build_workspace


class RpaScaffoldTest(unittest.TestCase):
    def test_java_python_and_external_templates_are_normal_apps(self):
        for language in ('java', 'python', 'external'):
            with self.subTest(language=language), tempfile.TemporaryDirectory() as temp:
                workspace = build_workspace(Path(temp))
                app = scaffold_app(workspace, 'Example Bot', 'Synthetic automation', 'com.example.bot', rpa=language)
                source = app.module_dir / 'src/main/java/com/example/bot/automation/BotConfiguration.java'
                java = source.read_text()
                self.assertIn('AutomationDefinition', java)
                self.assertIn('example-bot.run@1', java)
                self.assertIn('@Configuration("example-botAutomation")', java)
                self.assertIn('@Bean("example-botWorkflow")', java)
                self.assertIn('<artifactId>spring-boot-autoconfigure</artifactId>', (app.module_dir / 'pom.xml').read_text())
                self.assertEqual(language, json.loads((app.module_dir / 'automation-contract.json').read_text())['language'])
                if language == 'java':
                    self.assertIn('AutomationStep botStep', java)
                    self.assertNotIn('AutomationWorkerGrant', java)
                else:
                    self.assertIn('AutomationWorkerGrant', java)
                if language == 'python':
                    worker = app.module_dir / 'worker/src/bot/__init__.py'
                    ast.parse(worker.read_text())
                    self.assertIn('worker.poll(', worker.read_text())
                    for sdk in sdk_sources().glob('*.py'):
                        self.assertEqual(sdk.read_bytes(), (app.module_dir / 'worker/src/baobab_rpa' / sdk.name).read_bytes())

    def test_invalid_template_has_no_filesystem_side_effects(self):
        with tempfile.TemporaryDirectory() as temp:
            workspace = build_workspace(Path(temp))
            with self.assertRaises(ValueError):
                scaffold_app(workspace, 'Invalid', 'test', 'com.example.invalid', rpa='imaginary')
            self.assertFalse((workspace.apps_dir / 'baobab-invalid').exists())
