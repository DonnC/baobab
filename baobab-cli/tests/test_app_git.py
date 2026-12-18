import importlib.util
import json
import os
import shutil
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

from baobab_cli.services.app_install import delete_app, install_app_from_git, is_git_url
from baobab_cli.services.app_scaffold import scaffold_app
from baobab_cli.services.installed_apps_state import load_installed_apps_state
from tests.test_app_install import build_workspace, create_app_module

GIT = shutil.which('git') is not None
ROOT = Path(__file__).resolve().parents[2]


def git(*args, cwd):
    subprocess.run(['git', '-c', 'user.name=Test', '-c', 'user.email=test@example.org', *args],
                   cwd=cwd, check=True, capture_output=True)


def app_repository(root, app_id='expenses', dependencies=()):
    """A committed app repository standing in for a team's remote."""
    holder = build_workspace(root / 'holder')
    module = create_app_module(holder, app_id, 'baobab-' + app_id)
    manifest = module / 'src/main/resources/baobab-app.json'
    payload = json.loads(manifest.read_text())
    payload['dependencies'] = ['baobab-core', *dependencies]
    manifest.write_text(json.dumps(payload))
    git('init', '--quiet', cwd=module)
    git('add', '.', cwd=module)
    git('commit', '--quiet', '-m', 'Initial app', cwd=module)
    return module.as_uri()


class GitUrlTest(unittest.TestCase):
    def test_detects_git_sources_but_not_local_folders_or_zips(self):
        for source in ('https://github.com/team/baobab-expenses.git', 'git@github.com:team/expenses.git',
                       'ssh://git@host/expenses', 'file:///srv/git/expenses', 'https://host/team/expenses'):
            self.assertTrue(is_git_url(source), source)
        for source in ('baobab-apps/baobab-task', r'C:\apps\expenses', './expenses-release.zip'):
            self.assertFalse(is_git_url(source), source)


@unittest.skipUnless(GIT, 'git is required')
class GitInstallTest(unittest.TestCase):
    def test_clone_lands_in_apps_folder_as_working_repository(self):
        with tempfile.TemporaryDirectory() as temp:
            workspace = build_workspace(Path(temp) / 'ws')
            installed = install_app_from_git(workspace, app_repository(Path(temp)))
            self.assertEqual(workspace.apps_dir / 'baobab-expenses', installed.module_dir)
            self.assertTrue((installed.module_dir / '.git').is_dir())
            self.assertIn('expenses', [entry.app_id for entry in load_installed_apps_state(workspace).apps])
            self.assertEqual([], [p.name for p in workspace.apps_dir.iterdir() if p.name.startswith('.clone-')])

    def test_non_app_or_unmet_dependency_leaves_nothing_behind(self):
        with tempfile.TemporaryDirectory() as temp:
            workspace = build_workspace(Path(temp) / 'ws')
            plain = Path(temp) / 'plain'; plain.mkdir()
            (plain / 'README.md').write_text('not an app')
            git('init', '--quiet', cwd=plain); git('add', '.', cwd=plain); git('commit', '--quiet', '-m', 'x', cwd=plain)
            with self.assertRaisesRegex(ValueError, 'is not a Baobab app'):
                install_app_from_git(workspace, plain.as_uri())
            with self.assertRaisesRegex(ValueError, 'loans requires customer'):
                install_app_from_git(workspace, app_repository(Path(temp), 'loans', ['customer']))
            self.assertEqual([], list(workspace.apps_dir.iterdir()))

    def test_delete_refuses_unpushed_work_but_allows_pushed_clone(self):
        with tempfile.TemporaryDirectory() as temp:
            workspace = build_workspace(Path(temp) / 'ws')
            installed = install_app_from_git(workspace, app_repository(Path(temp)))
            (installed.module_dir / 'NOTES.md').write_text('local only')
            with self.assertRaisesRegex(ValueError, 'uncommitted or unpushed'):
                delete_app(workspace, 'expenses')
            (installed.module_dir / 'NOTES.md').unlink()
            delete_app(workspace, 'expenses')
            self.assertFalse(installed.module_dir.exists())

    def test_scaffolded_app_is_its_own_repository(self):
        with tempfile.TemporaryDirectory() as temp:
            workspace = build_workspace(Path(temp))
            created = scaffold_app(workspace, 'Expenses', 'test', 'com.example.expenses', author='Ada Lovelace', author_email='ada@example.com')
            self.assertTrue((created.module_dir / '.git').is_dir())
            self.assertIn('target/', (created.module_dir / '.gitignore').read_text())


class LauncherTest(unittest.TestCase):
    def launcher(self):
        spec = importlib.util.spec_from_file_location('baobab_bootstrap', ROOT / 'baobab.py')
        module = importlib.util.module_from_spec(spec); spec.loader.exec_module(module)
        return module.LAUNCHER

    def test_runs_enclosing_clone_from_nested_app_folder(self):
        with tempfile.TemporaryDirectory() as temp:
            clone = Path(temp) / 'clone'
            for folder in ('baobab-cli', 'baobab-core', 'baobab-apps/baobab-expenses/src'): (clone / folder).mkdir(parents=True)
            (clone / 'baobab.py').write_text('import sys, os; print("ran", os.getcwd(), *sys.argv[1:])')
            script = Path(temp) / 'launcher.py'; script.write_text(self.launcher())
            completed = subprocess.run([sys.executable, str(script), 'app', 'list'], capture_output=True, text=True,
                                       cwd=clone / 'baobab-apps/baobab-expenses/src')
            self.assertEqual(0, completed.returncode, completed.stderr)
            self.assertTrue(completed.stdout.startswith('ran'))
            self.assertTrue(completed.stdout.strip().endswith('app list'))

    def test_outside_a_clone_explains_what_to_do(self):
        with tempfile.TemporaryDirectory() as temp:
            script = Path(temp) / 'launcher.py'; script.write_text(self.launcher())
            completed = subprocess.run([sys.executable, str(script), 'up'], capture_output=True, text=True, cwd=temp,
                                       env={k: v for k, v in os.environ.items()})
            if os.name == 'nt' or not Path('/usr/local/bin/baobab').exists():
                self.assertNotEqual(0, completed.returncode)
                self.assertIn('Not inside a Baobab clone', completed.stderr)


if __name__ == '__main__':
    unittest.main()
