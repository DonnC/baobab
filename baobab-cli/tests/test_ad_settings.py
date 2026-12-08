import os
import tempfile
import unittest
from pathlib import Path
from baobab_cli.services.ad_settings import read, save

class AdSettingsTest(unittest.TestCase):
    def test_private_roundtrip_and_rejected_transport_preserves_file(self):
        with tempfile.TemporaryDirectory() as root:
            path = Path(root) / 'authentication-ad.properties'
            values = {'enabled':'true','url':'ldaps://directory.example.org:636','base':'DC=example,DC=org',
                      'bind-user':'reader@example.org','bind-password':'value:=\\é\nline🔐',
                      'tenant':'default','source':'ad','user-filter':'(mail=*)'}
            save(path, values)
            self.assertEqual(values, read(path))
            if os.name != 'nt': self.assertEqual(0o600, path.stat().st_mode & 0o777)
            previous = path.read_bytes()
            with self.assertRaises(ValueError): save(path, values | {'url':'ldap://directory.example.org'})
            self.assertEqual(previous, path.read_bytes())

    def test_guided_setup_masks_password_and_can_enable_desk_management(self):
        from typer.testing import CliRunner
        from baobab_cli.cli import app
        with tempfile.TemporaryDirectory() as root:
            config = Path(root) / '.baobab'
            config.mkdir()
            (config / 'production-runtime.json').write_text('{}')
            answer = 'y\nldaps://directory.example.org:636\nDC=example,DC=org\nreader@example.org\n\n\n\n\nprivate-test-value\nn\ny\n'
            result = CliRunner().invoke(app, ['auth','configure-ad','--target',root], input=answer)
            self.assertEqual(0, result.exit_code, result.output)
            self.assertNotIn('private-test-value', result.output)
            values = read(config / 'authentication-ad.properties')
            self.assertEqual('private-test-value', values['bind-password'])
            self.assertEqual('true', values['settings-enabled'])
