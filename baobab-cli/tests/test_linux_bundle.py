import hashlib
import io
import json
import tempfile
import unittest
import zipfile
from pathlib import Path
from unittest.mock import patch

from typer.testing import CliRunner

from baobab_cli.cli import app
from baobab_cli.services import linux_bundle


def installer_with(files: dict[str, bytes], root: Path) -> Path:
    """A baobab-install.sh: a script followed by a release ZIP, as `release bundle` writes it."""
    files = dict(files)
    files['SHA256SUMS'] = ''.join(f'{hashlib.sha256(data).hexdigest()}  {name}\n'
                                  for name, data in sorted(files.items())).encode()
    payload = io.BytesIO()
    with zipfile.ZipFile(payload, 'w') as package:
        for name, data in files.items():
            package.writestr(name, data)
    path = root / 'baobab-install.sh'
    path.write_bytes(b'#!/usr/bin/env bash\necho installer\nexit\n' + payload.getvalue())
    return path


class LinuxBundleTest(unittest.TestCase):
    def setUp(self):
        self.root = Path(tempfile.mkdtemp())
        self.files = {'bundle.json': json.dumps({'framework': '0.1.0', 'cli': '0.2.0'}).encode(),
                      'deploy/install-runtime.sh': b'#!/usr/bin/env bash\n',
                      'cli/baobab_cli-0.2.0-py3-none-any.whl': b'wheel'}

    def test_a_script_with_an_appended_release_verifies(self):
        bundle = linux_bundle.verify(installer_with(self.files, self.root))
        self.assertEqual('0.2.0', bundle['cli'])

    def test_a_damaged_release_is_refused(self):
        installer = installer_with(self.files, self.root)
        installer.write_bytes(installer.read_bytes().replace(b'wheel', b'WHEEL'))  # one file's bytes, same size
        with self.assertRaisesRegex(ValueError, 'damaged'):
            linux_bundle.verify(installer)
        plain = self.root / 'not-an-installer.sh'
        plain.write_text('echo hello\n')
        with self.assertRaisesRegex(ValueError, 'not a Baobab installer'):
            linux_bundle.verify(plain)

    def test_importing_replaces_the_kept_release(self):
        store = self.root / 'var/lib/baobab/release'
        store.mkdir(parents=True)
        (store / 'old.txt').write_text('previous release')
        linux_bundle.import_release(installer_with(self.files, self.root), store)
        self.assertFalse((store / 'old.txt').exists())
        self.assertTrue((store / 'deploy/install-runtime.sh').is_file())
        self.assertFalse(store.with_name('release.pending').exists())
        self.assertFalse(store.with_name('release.previous').exists())

    def test_adding_a_site_needs_root(self):
        with patch.object(linux_bundle, 'is_root', return_value=False):
            result = CliRunner().invoke(app, ['site', 'add', 'acme', '--port', '8082'])
        self.assertEqual(1, result.exit_code)
        self.assertIn('sudo baobab site add', result.output)


if __name__ == '__main__':
    unittest.main()
