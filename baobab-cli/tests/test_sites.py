import json
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

from typer.testing import CliRunner

from baobab_cli.cli import app
from baobab_cli.commands import site
from baobab_cli.services import operator


class SiteTest(unittest.TestCase):
    def setUp(self):
        self.registry = Path(tempfile.mkdtemp())
        for name, port in (('default', 8081), ('acme', 8082)):
            (self.registry / f'{name}.json').write_text(json.dumps({
                'name': name, 'prefix': f'/srv/baobab-{name}', 'port': str(port), 'context_path': '/baobab',
                'unit': 'baobab.service' if name == 'default' else f'baobab-{name}.service',
                'command': '/usr/local/bin/baobab' if name == 'default' else f'/usr/local/bin/baobab-{name}',
                'database': f'jdbc:postgresql://db:5432/{name}'}))
        (self.registry / 'broken.json').write_text('{not json')

    def test_lists_every_registered_site_and_skips_unreadable_entries(self):
        sites = site.load_sites([self.registry])
        self.assertEqual(['acme', 'default'], [entry['name'] for entry in sites])

    def test_list_command_shows_each_sites_port_service_and_state(self):
        with patch.object(site, 'registries', return_value=[self.registry]), \
                patch.object(site, 'readiness', side_effect=lambda entry: 'ready' if entry['name'] == 'acme' else 'stopped'):
            result = CliRunner().invoke(app, ['site', 'list'])
        self.assertEqual(0, result.exit_code, result.output)
        self.assertIn('acme     ready     127.0.0.1:8082/baobab  baobab-acme.service  baobab-acme', result.output)
        self.assertIn('default  stopped   127.0.0.1:8081/baobab  baobab.service  baobab', result.output)

    def test_installer_sudo_rule_covers_each_sites_own_unit_only(self):
        base = {'port': 8082, 'manager': 'systemd', 'context_path': '/baobab', 'service_sudo': True}
        operator.validate_settings(base | {'service': 'baobab-acme.service'})
        operator.validate_settings(base | {'service': 'baobab.service'})
        for other in ('nginx.service', 'baobab-.service', 'baobab-ACME.service'):
            with self.assertRaises(ValueError):
                operator.validate_settings(base | {'service': other})


if __name__ == '__main__':
    unittest.main()
