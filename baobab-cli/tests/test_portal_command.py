"""The portal commands say what each value is, and ask for the ones left out."""
import json
import tempfile
import unittest
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import patch

from typer.testing import CliRunner

from baobab_cli.cli import app
from baobab_cli.commands import portal as command


def run(*arguments, answers=None):
    return CliRunner().invoke(app, ['portal', *arguments], input=answers)


class PortalCommandTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        root = Path(temp.name)

        def add(app_id, *portals):
            resources = root / 'baobab-apps' / app_id / 'src/main/resources'
            (resources / 'baobab').mkdir(parents=True)
            (resources / 'baobab-app.json').write_text('{}')
            if portals:
                (resources / 'baobab/portals.json').write_text(json.dumps({'version': 1, 'portals': [
                    {'id': name, 'prefix': f'/{name}', 'source': f'portals/{name}', 'metadata': {}} for name in portals]}))
            return SimpleNamespace(app_id=app_id, app_label=app_id.title(), manifest_path=resources / 'baobab-app.json')

        self.space = space = SimpleNamespace(apps=[], add=add, calls=[])
        for name, value in {
            'resolve_workspace': lambda: space,
            'discover_apps': lambda _: space.apps,
            'module_for': lambda _, owner: root / 'baobab-apps' / owner,
            'create_portal': lambda _, *values: space.calls.append(values) or root,
            'build_portal': lambda _, *values: space.calls.append(values) or root,
        }.items():
            patcher = patch.object(command, name, value)
            patcher.start()
            self.addCleanup(patcher.stop)

    def test_create_names_every_value(self):
        result = run('create', '--app', 'task', '--name', 'customer', '--path', '/customer', '--no-install')
        self.assertEqual(0, result.exit_code, result.output)
        self.assertEqual([('task', 'customer', '/customer', False)], self.space.calls)

    def test_create_asks_for_what_is_missing_and_asks_again_after_a_wrong_answer(self):
        self.space.apps = [self.space.add('sales'), self.space.add('task')]
        with patch('baobab_cli.interaction.interactive', lambda: True):
            result = run('create', answers='9\n2\nMy Portal\ncustomer\n\n')
        self.assertEqual(0, result.exit_code, result.output)
        self.assertIn('2. Task (task)', result.output)
        self.assertIn('[/customer]', result.output)
        self.assertEqual([('task', 'customer', '/customer', True)], self.space.calls)

    def test_without_a_terminal_it_says_which_option_to_pass(self):
        self.space.apps = [self.space.add('sales'), self.space.add('task')]
        with patch('baobab_cli.interaction.interactive', lambda: False):
            result = run('create', '--name', 'customer')
            self.assertNotEqual(0, result.exit_code)
            self.assertIn('--app', result.output)
            self.assertNotEqual(0, run('create', '--app', 'task').exit_code)
        self.assertEqual([], self.space.calls)

    def test_the_only_portal_needs_no_question(self):
        self.space.apps = [self.space.add('sales'), self.space.add('task', 'operations')]
        result = run('build')
        self.assertEqual(0, result.exit_code, result.output)
        self.assertEqual([('task', 'operations')], self.space.calls)

    def test_an_app_without_portals_says_how_to_add_one(self):
        self.space.add('sales')
        result = run('build', '--app', 'sales')
        self.assertNotEqual(0, result.exit_code)
        self.assertIn('portal create --app sales', ' '.join(result.output.split()))


if __name__ == '__main__':
    unittest.main()
