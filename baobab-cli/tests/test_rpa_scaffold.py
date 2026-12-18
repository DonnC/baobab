import ast
import json
import tempfile
import unittest
from pathlib import Path
from baobab_cli.services.app_scaffold import scaffold_app
from baobab_cli.services.rpa_scaffold import sdk_sources
from baobab_cli.services.external_rpa_scaffold import scaffold_external
from tests.test_app_install import build_workspace


class RpaScaffoldTest(unittest.TestCase):
    def test_native_java_app_uses_manifest_version_once(self):
        with tempfile.TemporaryDirectory() as temp:
            workspace=build_workspace(Path(temp))
            app=scaffold_app(workspace,'Example Bot','Synthetic automation','com.example.bot',rpa='java', author='Ada Lovelace', author_email='ada@example.com')
            source=app.module_dir/'src/main/java/com/example/bot/automation/BotConfiguration.java'
            self.assertIn('WorkflowIdentity.forApp',source.read_text())
            self.assertIn('identity.version()',source.read_text())
            self.assertNotIn('@1',source.read_text())
            self.assertIn('context.checkControl()',source.with_name('RunStep.java').read_text())
            self.assertFalse((app.module_dir/'worker').exists())

    def test_standalone_python_has_no_java_manifest_or_registry_side_effect_and_sdk_has_its_own_directory(self):
        with tempfile.TemporaryDirectory() as temp:
            root=Path(temp)/'independent'
            scaffold_external(root,'Independent','python')
            self.assertFalse((root/'pom.xml').exists())
            self.assertFalse((root/'src/main/resources/baobab-app.json').exists())
            self.assertFalse((root.parent/'.baobab').exists())
            for source in (root/'src/bot').glob('*.py'): ast.parse(source.read_text())
            for sdk in sdk_sources().glob('*.py'):
                self.assertEqual(sdk.read_bytes(),(root/'sdk/python/src/baobab_rpa'/sdk.name).read_bytes())
            self.assertFalse((root/'src/baobab_rpa').exists())
            self.assertIn('dynamic = ["version"]',(root/'pyproject.toml').read_text())
            self.assertEqual('0.1.0',json.loads((root/'rpa.json').read_text())['version'])

    def test_standalone_java_uses_only_the_independent_sdk_and_optional_managed_mode(self):
        with tempfile.TemporaryDirectory() as temp:
            root=scaffold_external(Path(temp)/'java','Independent Java','java','com.example.external')
            pom=(root/'pom.xml').read_text()
            self.assertIn('baobab-rpa-sdk',pom)
            self.assertNotIn('baobab-core',pom)
            self.assertNotIn('<parent>',pom)
            bot=(root/'src/main/java/com/example/external/Bot.java').read_text()
            self.assertIn('--managed',bot)
            self.assertIn('new AutomationStepContext',bot)
            self.assertNotIn('@1',bot)
            self.assertIn('${project.version}',(root/'src/main/resources/rpa.json').read_text())

    def test_invalid_templates_have_no_filesystem_side_effects(self):
        with tempfile.TemporaryDirectory() as temp:
            workspace=build_workspace(Path(temp))
            for language in ('python','external','imaginary'):
                with self.assertRaises(ValueError): scaffold_app(workspace,'Invalid','test','com.example.invalid',rpa=language, author='Ada Lovelace', author_email='ada@example.com')
            self.assertFalse((workspace.apps_dir/'baobab-invalid').exists())
            with self.assertRaises(ValueError): scaffold_external(Path(temp)/'invalid','Invalid','imaginary')
            self.assertFalse((Path(temp)/'invalid').exists())
