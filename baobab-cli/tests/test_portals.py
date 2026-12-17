from __future__ import annotations

import json
import tempfile
import unittest
import zipfile
from unittest.mock import patch
from pathlib import Path

from tests.test_app_install import build_workspace, create_app_module
from baobab_cli.services.portals import register_portal, stage_portal, validate_prefix, create_portal, build_installed_portals, configure_angular_portal, serve_portal, build_ui_components
from baobab_cli.services.portal_testing import uses_karma
from baobab_cli.services.installed_apps_state import upsert_installed_app


def desk_package(workspace):
    path = workspace.root / 'desk/package.json'
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text('{"dependencies":{"@angular/aria":"^22.0.0","@angular/cdk":"^22.0.0"}}')


class PortalTest(unittest.TestCase):
    def test_only_karma_portals_are_asked_for_a_browser(self):
        with tempfile.TemporaryDirectory() as temporary:
            source = Path(temporary)
            for builder, karma in [('@angular/build:karma', True), ('@angular-devkit/build-angular:karma', True), ('@angular/build:unit-test', False)]:
                (source / 'angular.json').write_text(json.dumps({'projects': {'customer': {'architect': {'test': {'builder': builder}}}}}))
                with self.subTest(builder=builder):
                    self.assertEqual(karma, uses_karma(source))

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
            sdk = workspace.root / 'sdk/typescript/portal'
            sdk.mkdir(parents=True)
            (sdk / 'package.json').write_text('{"name":"@baobab/portal-sdk"}')
            source = workspace.apps_dir / 'baobab-task/portals/custom'
            (source / 'src').mkdir(parents=True)
            (source / 'package.json').write_text('{"dependencies":{"custom-module":"1.2.3"},"scripts":{"start":"custom-start"}}')
            (source / '.postcssrc.json').write_text('{"plugins":{"custom-postcss":{}}}')
            (source / 'src/styles.css').write_text('.app-brand { color: green; }')
            (source / 'angular.json').write_text('{"projects":{"custom":{"architect":{"build":{"options":{"browser":"src/main.ts"}}}}}}')
            (source / 'tsconfig.spec.json').write_text('/* Angular */\n{"compilerOptions": {\n    "types": []}}')
            desk_package(workspace)
            configure_angular_portal(workspace, source)
            configure_angular_portal(workspace, source)
            package = json.loads((source / 'package.json').read_text())
            self.assertEqual('1.2.3', package['dependencies']['custom-module'])
            self.assertEqual('custom-start', package['scripts']['start'])
            self.assertIn('custom-postcss', json.loads((source / '.postcssrc.json').read_text())['plugins'])
            css = (source / 'src/styles.css').read_text()
            self.assertEqual(1, css.count('@import "tailwindcss"'))
            self.assertEqual(1, css.count('@baobab/ui/components.css'))
            self.assertEqual('file:../../../../desk/projects/ui-angular', package['dependencies']['@baobab/ui-angular'])
            self.assertEqual('^22.0.0', package['dependencies']['@angular/aria'])
            self.assertEqual(1, (source / 'tsconfig.spec.json').read_text().count('"../../../../desk/projects/ui-angular/dist/public-api"'))
            options = json.loads((source / 'angular.json').read_text())['projects']['custom']['architect']['build']['options']
            self.assertEqual({'browser': 'src/main.ts', 'preserveSymlinks': True}, options)
            self.assertIn('.app-brand', css)

    def test_shared_components_are_compiled_for_portals_that_use_them_and_only_when_changed(self):
        with tempfile.TemporaryDirectory() as temporary:
            workspace = build_workspace(Path(temporary))
            library = workspace.root / 'desk/projects/ui-angular'
            (library / 'src').mkdir(parents=True)
            for name in ('package.json', 'tsconfig.json', 'src/public-api.ts'):
                (library / name).write_text('{}')
            compiler = workspace.root / 'desk/node_modules/@angular/compiler-cli/bundles/src/bin/ngc.js'
            compiler.parent.mkdir(parents=True); compiler.write_text('')
            plain, using = workspace.root / 'plain', workspace.root / 'using'
            plain.mkdir(); (plain / 'package.json').write_text('{}')
            using.mkdir(); (using / 'package.json').write_text('{"dependencies":{"@baobab/ui-angular":"file:x"}}')
            def compile_library(command, **kwargs):
                (library / 'dist').mkdir(); (library / 'dist/public-api.js').write_text('')
            with patch('baobab_cli.services.portals.subprocess.run', side_effect=compile_library) as run, \
                 patch('baobab_cli.services.prerequisites.resolve_node', return_value='node'):
                build_ui_components(workspace, plain)
                run.assert_not_called()
                build_ui_components(workspace, using)
                build_ui_components(workspace, using)
            run.assert_called_once()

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
            sdk = workspace.root / 'sdk/typescript/portal'
            sdk.mkdir(parents=True)
            (sdk / 'package.json').write_text('{"name":"@baobab/portal-sdk","version":"0.1.0"}')
            desk_package(workspace)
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
            self.assertEqual('file:../../../../sdk/typescript/portal', package['dependencies']['@baobab/portal-sdk'])
            self.assertIn('tailwindcss', package['devDependencies'])
            self.assertIn('@tailwindcss/postcss', json.loads((source / '.postcssrc.json').read_text())['plugins'])
            self.assertIn('@import "tailwindcss"', (source / 'src/styles.css').read_text())
            self.assertIn('/customer/', (source / 'src/index.html').read_text())
            self.assertIn('@baobab/portal-sdk', (source / 'README.md').read_text())
            self.assertIn('main Baobab server', (source / 'README.md').read_text())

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
            (build / 'main-abc.js').unlink()
            (build / 'main-def.js').write_text('console.log("rebuilt")')
            (build / 'media').mkdir(); (build / 'media/logo.svg').write_text('<svg/>')
            stage_portal(workspace, 'task', 'customer', build)
            self.assertEqual(['index.html', 'main-def.js', 'media', 'media/logo.svg'],
                             sorted(p.relative_to(destination).as_posix() for p in destination.rglob('*')))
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
