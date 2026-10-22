from __future__ import annotations

import json
import tempfile
import unittest
import zipfile
from unittest.mock import patch
from pathlib import Path

from tests.test_app_install import build_workspace, create_app_module
from baobab_cli.services.portals import register_portal, stage_portal, validate_prefix, create_portal, build_installed_portals, configure_angular_portal, serve_portal
from baobab_cli.services.installed_apps_state import upsert_installed_app
from baobab_cli.services.app_install import package_app


class PortalTest(unittest.TestCase):
    def test_dev_requires_running_backend_before_starting_a_frontend_process(self):
        with tempfile.TemporaryDirectory() as temporary:
            workspace = build_workspace(Path(temporary))
            module = create_app_module(workspace, 'task', 'baobab-task')
            source = module / 'portals/custom'
            source.mkdir(parents=True)
            register_portal(workspace, 'task', 'custom', '/custom', source)
            with patch('baobab_cli.services.portals.urlopen', side_effect=OSError('offline')), \
                 patch('baobab_cli.services.portals.subprocess.run') as launch:
                with self.assertRaisesRegex(ValueError, 'running Baobab backend'):
                    serve_portal(workspace, 'task', 'custom', 4300, 'http://127.0.0.1:8080')
                launch.assert_not_called()
                self.assertFalse((source / '.baobab-proxy.json').exists())

    def test_configure_preserves_app_extensions_and_is_idempotent(self):
        with tempfile.TemporaryDirectory() as temporary:
            workspace = build_workspace(Path(temporary))
            sdk = workspace.root / 'baobab-portal-sdk'
            sdk.mkdir()
            (sdk / 'package.json').write_text('{"name":"@baobab/portal-sdk"}')
            source = workspace.apps_dir / 'baobab-task/portals/custom'
            (source / 'src').mkdir(parents=True)
            (source / 'package.json').write_text('{"dependencies":{"custom-module":"1.2.3"},"scripts":{"start":"custom-start"}}')
            (source / '.postcssrc.json').write_text('{"plugins":{"custom-postcss":{}}}')
            (source / 'src/styles.css').write_text('.app-brand { color: green; }')
            configure_angular_portal(workspace, source)
            configure_angular_portal(workspace, source)
            package = json.loads((source / 'package.json').read_text())
            self.assertEqual('1.2.3', package['dependencies']['custom-module'])
            self.assertEqual('custom-start', package['scripts']['start'])
            self.assertIn('custom-postcss', json.loads((source / '.postcssrc.json').read_text())['plugins'])
            css = (source / 'src/styles.css').read_text()
            self.assertEqual(1, css.count('@import "tailwindcss"'))
            self.assertIn('.app-brand', css)

    def test_setup_builds_only_installed_enabled_portals(self):
        with tempfile.TemporaryDirectory() as temporary:
            workspace = build_workspace(Path(temporary))
            module = create_app_module(workspace, 'task', 'baobab-task')
            source = module / 'portals/operations'
            source.mkdir(parents=True)
            (source / 'angular.json').write_text('{}')
            register_portal(workspace, 'task', 'operations', '/task-portal', source)
            upsert_installed_app(workspace, 'task', 'baobab-task', installed=True, enabled=False)
            with patch('baobab_cli.services.portals.build_portal') as build:
                self.assertEqual([], build_installed_portals(workspace))
                build.assert_not_called()
                upsert_installed_app(workspace, 'task', 'baobab-task', installed=True, enabled=True)
                self.assertEqual([('task', 'operations')], build_installed_portals(workspace))
                build.assert_called_once_with(workspace, 'task', 'operations')
    def test_create_links_framework_sdk_and_configures_tailwind_without_copying_client(self):
        with tempfile.TemporaryDirectory() as temporary:
            workspace = build_workspace(Path(temporary))
            module = create_app_module(workspace, 'task', 'baobab-task')
            sdk = workspace.root / 'baobab-portal-sdk'
            sdk.mkdir()
            (sdk / 'package.json').write_text('{"name":"@baobab/portal-sdk","version":"0.1.0"}')
            def scaffold(command, **kwargs):
                source = kwargs['cwd'] / command[command.index('--directory') + 1]
                (source / 'src').mkdir(parents=True)
                (source / 'angular.json').write_text('{}')
                (source / 'package.json').write_text('{"dependencies":{},"devDependencies":{}}')
                (source / 'src/styles.css').write_text('/* application styles */')
                (source / 'src/index.html').write_text('<base href="/">')
            with patch('baobab_cli.services.portals.shutil.which', return_value='ng'), \
                 patch('baobab_cli.services.portals.subprocess.run', side_effect=scaffold) as run:
                source = create_portal(workspace, 'task', 'customer', '/customer', install=False)
            self.assertIn('--skip-install=true', run.call_args.args[0])
            self.assertFalse((source / 'src/baobab-api.ts').exists())
            package = json.loads((source / 'package.json').read_text())
            self.assertEqual('file:../../../../baobab-portal-sdk', package['dependencies']['@baobab/portal-sdk'])
            self.assertIn('tailwindcss', package['devDependencies'])
            self.assertIn('@tailwindcss/postcss', json.loads((source / '.postcssrc.json').read_text())['plugins'])
            self.assertIn('@import "tailwindcss"', (source / 'src/styles.css').read_text())
            self.assertIn('/customer/', (source / 'src/index.html').read_text())
            self.assertIn('@baobab/portal-sdk', (source / 'README.md').read_text())
            self.assertIn('main Baobab server', (source / 'README.md').read_text())

    def test_package_keeps_bundle_and_source_but_not_dependencies(self):
        with tempfile.TemporaryDirectory() as temporary:
            workspace = build_workspace(Path(temporary))
            module = create_app_module(workspace, 'task', 'baobab-task')
            for name in ('node_modules/private.js', 'portals/customer/node_modules/private.js',
                         'portals/customer/.env', 'src/main/resources/baobab/portals/customer/main.js',
                         'portals/customer/src/main.ts'):
                path = module / name
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_text('fixture')
            result = package_app(workspace, 'task')
            with zipfile.ZipFile(result.output_file) as archive:
                entries = archive.namelist()
            self.assertFalse(any('node_modules' in name or name.endswith('.env') for name in entries))
            self.assertTrue(any(name.endswith('/customer/main.js') for name in entries))
            self.assertTrue(any(name.endswith('/src/main.ts') for name in entries))

    def test_rejects_reserved_and_ambiguous_routes(self):
        for prefix in ('/', '/api', '/desk/customer', '/files', '/baobab-ws', '/customer/../api', '/customer?x=1', '/Customer'):
            with self.subTest(prefix=prefix), self.assertRaises(ValueError):
                validate_prefix(prefix)
        self.assertEqual('/customer', validate_prefix('/customer/'))

    def test_register_stage_and_preserve_source(self):
        with tempfile.TemporaryDirectory() as temporary:
            workspace = build_workspace(Path(temporary))
            module = create_app_module(workspace, 'task', 'baobab-task')
            source = module / 'portals/customer'
            source.mkdir(parents=True)
            (source / 'angular.json').write_text('{}')
            register_portal(workspace, 'task', 'customer', '/customer', source)
            build = source / 'dist/browser'
            build.mkdir(parents=True)
            (build / 'index.html').write_text('<base href="/customer/"><app-root></app-root>')
            (build / 'main-abc.js').write_text('console.log("portal")')
            destination = stage_portal(workspace, 'task', 'customer', build)
            self.assertTrue((destination / 'main-abc.js').exists())
            manifest = json.loads((module / 'src/main/resources/baobab/portals.json').read_text())
            self.assertEqual('/customer', manifest['portals'][0]['prefix'])
            self.assertEqual({}, manifest['portals'][0]['metadata'])
            self.assertTrue((source / 'angular.json').exists())

    def test_rejects_overlap_and_unsafe_builds(self):
        with tempfile.TemporaryDirectory() as temporary:
            workspace = build_workspace(Path(temporary))
            module = create_app_module(workspace, 'task', 'baobab-task')
            source = module / 'portal-source'
            source.mkdir()
            register_portal(workspace, 'task', 'customer', '/customer', source)
            with self.assertRaises(ValueError):
                register_portal(workspace, 'task', 'nested', '/customer/nested', source)
            with self.assertRaises(ValueError):
                register_portal(workspace, 'task', '../bad', '/bad', source)
            with self.assertRaises(ValueError):
                stage_portal(workspace, 'task', 'customer', source)
            (source / 'index.html').write_text('<base href="/">')
            with self.assertRaises(ValueError):
                stage_portal(workspace, 'task', 'customer', source)
