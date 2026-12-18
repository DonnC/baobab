import json
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

from baobab_cli.services import release
from baobab_cli.services.app_scaffold import check_author, scaffold_app
from tests.test_app_install import build_workspace, create_app_module


class AppAuthorTest(unittest.TestCase):
    def test_a_new_app_records_its_author_and_email(self):
        with tempfile.TemporaryDirectory() as temp, patch('baobab_cli.services.app_scaffold.init_git_repository'):
            workspace = build_workspace(Path(temp))
            created = scaffold_app(workspace, 'Loans', 'test', 'com.example.loans', author=' Ada Lovelace ', author_email='ada@example.com')
            manifest = json.loads((created.module_dir / 'src/main/resources/baobab-app.json').read_text())
            self.assertEqual(('Ada Lovelace', 'ada@example.com'), (manifest['author'], manifest['author_email']))

    def test_an_app_without_an_owner_is_refused(self):
        for author, email in (('', 'ada@example.com'), ('Unknown', 'ada@example.com'), ('Ada', ''), ('Ada', 'ada.example.com')):
            with self.subTest(author=author, email=email), self.assertRaises(ValueError):
                check_author(author, email)

    def test_release_needs_an_author_and_accepts_older_apps_without_an_email(self):
        self.assertEqual(('Ada', ''), check_author('Ada', '', email_required=False))
        with self.assertRaises(ValueError):
            check_author('Ada', 'not-an-email', email_required=False)
        with tempfile.TemporaryDirectory() as temp:
            workspace = build_workspace(Path(temp))
            module = create_app_module(workspace, 'loans', 'baobab-loans')
            path = module / 'src/main/resources/baobab-app.json'
            path.write_text(json.dumps({**json.loads(path.read_text()), 'author': 'Unknown'}))
            with self.assertRaisesRegex(ValueError, 'needs an author'):
                release.package_compiled_app(workspace, 'loans', Path(temp) / 'loans.zip', build=False)


if __name__ == '__main__':
    unittest.main()
