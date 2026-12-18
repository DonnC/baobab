"""Developer-owned frontends: local serve, build and ship with an installed app."""
from __future__ import annotations

import json
import os
import re
import shutil
import subprocess
from urllib.request import urlopen
from pathlib import Path

from baobab_cli.services.app_install import find_app_manifest
from baobab_cli.services.app_manifest import discover_apps
from baobab_cli.services.workspace import Workspace
from baobab_cli.services.node_runtime import run_npm
from baobab_cli.services.installed_apps_state import load_installed_apps_state

RESERVED = {'api', 'desk', 'desk-ui', 'login', 'signup', 'files', 'actuator', 'h2-console', 'ws', 'baobab-ws', 'error', 'swagger-ui', 'v3'}
MANIFEST = Path('src/main/resources/baobab/portals.json')
UI_COMPONENTS = Path('desk/projects/ui-angular')
SHARED_STYLES = [
    ('tailwindcss', '@import "tailwindcss";'),
    ('@baobab/ui/tokens.css', '@import "@baobab/ui/tokens.css";'),
    ('@baobab/ui/components.css', '@import "@baobab/ui/components.css" layer(components);'),
    ('@baobab/ui/tailwind-theme.css', '@import "@baobab/ui/tailwind-theme.css";'),
]


def validate_prefix(prefix: str) -> str:
    prefix = prefix.rstrip('/')
    if not re.fullmatch(r'/[a-z][a-z0-9-]*(/[a-z][a-z0-9-]*)*', prefix) or prefix.split('/')[1] in RESERVED:
        raise ValueError('Use a non-reserved URL prefix such as /customer or /partners/supplier.')
    return prefix


def module_for(workspace: Workspace, app: str) -> Path:
    module = find_app_manifest(workspace, app).manifest_path.parents[3].resolve()
    if module.parent != workspace.apps_dir.resolve():
        raise ValueError('Portal owner must be a managed Baobab app.')
    return module


def validate_name(name: str) -> str:
    if not re.fullmatch(r'[a-z][a-z0-9-]*', name):
        raise ValueError('Use a lowercase portal name such as customer.')
    return name


def require_free_prefix(workspace: Workspace, prefix: str) -> None:
    for manifest in discover_apps(workspace):
        owner = manifest.manifest_path.parents[3]
        for item in load_manifest(owner)['portals']:
            other = item['prefix']
            if other == prefix or other.startswith(prefix + '/') or prefix.startswith(other + '/'):
                raise ValueError(f'Portal prefix overlaps {other}.')
        for page in (owner / 'src/main/resources/baobab/web-pages').glob('*.webpage.json'):
            route = json.loads(page.read_text(encoding='utf-8')).get('route_path', '').rstrip('/')
            if route == prefix or route.startswith(prefix + '/'):
                raise ValueError(f'Portal prefix shadows app Web Page {route}.')


def load_manifest(module: Path) -> dict:
    path = module / MANIFEST
    if not path.exists():
        return {'version': 1, 'portals': []}
    payload = json.loads(path.read_text(encoding='utf-8'))
    if payload.get('version') != 1 or not isinstance(payload.get('portals'), list):
        raise ValueError('Unsupported portal manifest.')
    return payload


def register_portal(workspace: Workspace, app: str, name: str, prefix: str, source: Path) -> dict:
    validate_name(name)
    prefix = validate_prefix(prefix)
    module = module_for(workspace, app)
    source = source.expanduser().resolve()
    if not source.is_dir() or not source.is_relative_to(module):
        raise ValueError('Keep frontend source inside its app module so it can be packaged and shipped.')
    payload = load_manifest(module)
    if any(item['id'] == name for item in payload['portals']):
        raise ValueError('Portal already registered; edit portals.json intentionally to change it.')
    require_free_prefix(workspace, prefix)
    portal = {'id': name, 'prefix': prefix, 'source': source.relative_to(module).as_posix(), 'metadata': {}}
    payload['portals'].append(portal)
    path = module / MANIFEST
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(payload, indent=2) + '\n', encoding='utf-8')
    return portal


def find_portal(workspace: Workspace, app: str, name: str) -> tuple[Path, dict]:
    module = module_for(workspace, app)
    for portal in load_manifest(module)['portals']:
        if portal['id'] == name:
            if not re.fullmatch(r'[a-z][a-z0-9-]*', name):
                break
            validate_prefix(portal['prefix'])
            return module, portal
    raise ValueError(f'Portal not registered: {name}')


def stage_portal(workspace: Workspace, app: str, name: str, build: Path) -> Path:
    module, portal = find_portal(workspace, app, name)
    build = build.resolve()
    if not (build / 'index.html').is_file():
        raise ValueError('Build directory must contain index.html (Angular usually uses dist/<name>/browser).')
    html = (build / 'index.html').read_text(encoding='utf-8')
    if not re.search(r'<base\s+href=[\"\']' + re.escape(portal['prefix'] + '/') + r'[\"\']\s*/?>', html):
        raise ValueError(f"Build with base href {portal['prefix']}/ before staging.")
    files = list(build.rglob('*'))
    if any(path.is_symlink() for path in files):
        raise ValueError('Portal builds must not contain symbolic links.')
    if any(path.is_file() and (path.suffix in {'.map', '.env', '.pem', '.key'}
           or any(part.startswith('.') for part in path.relative_to(build).parts)) for path in files):
        raise ValueError('Do not publish source maps, dotfiles or credentials in a portal bundle.')
    destination = module / 'src/main/resources/baobab/portals' / name
    if destination.resolve() != destination.absolute() or destination.is_relative_to(build):
        raise ValueError('Unsafe staging destination.')
    destination.mkdir(parents=True, exist_ok=True)
    # Assets first, entry point last, so the staged portal is never half-written.
    staged = set()
    for path in files:
        if path.is_file() and path.name != 'index.html':
            target = destination / path.relative_to(build)
            target.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(path, target)
            staged.add(target)
    entry = destination / '.index.html.pending'
    shutil.copy2(build / 'index.html', entry)
    entry.replace(destination / 'index.html')
    # The staged folder ships inside the app's source and release, so it holds exactly one build.
    for path in sorted(destination.rglob('*'), reverse=True):
        if path.is_file() and path.name != 'index.html' and path not in staged:
            path.unlink()
        elif path.is_dir() and not any(path.iterdir()):
            path.rmdir()
    return destination


def angular_command(workspace: Workspace, source: Path) -> list[str]:
    executable = 'ng.cmd' if os.name == 'nt' else 'ng'
    for root in (source, workspace.root / 'desk'):
        candidate = root / 'node_modules/.bin' / executable
        if candidate.is_file():
            return [str(candidate)]
    global_cli = shutil.which(executable)
    if global_cli:
        return [global_cli]
    raise ValueError('Angular CLI not found. Install frontend dependencies or install an Angular CLI explicitly.')


def create_portal(workspace: Workspace, app: str, name: str, prefix: str, install: bool = True) -> Path:
    """Use the actual Angular CLI, not a framework-specific replacement for Angular scaffolding."""
    validate_name(name)
    prefix = validate_prefix(prefix)
    module = module_for(workspace, app)
    require_free_prefix(workspace, prefix)
    source = module / 'portals' / name
    if source.exists():
        raise ValueError('Portal source already exists; use portal register instead.')
    # A desk-local CLI falls back to the desk's angular.json even when cwd is outside it.
    executable = 'ng.cmd' if os.name == 'nt' else 'ng'
    global_cli = shutil.which(executable)
    if global_cli:
        scaffold = [global_cli]
    else:
        npx = shutil.which('npx.cmd' if os.name == 'nt' else 'npx')
        cli_package = workspace.root / 'desk/node_modules/@angular/cli/package.json'
        if not npx or not cli_package.is_file():
            raise ValueError('Install an Angular CLI explicitly before creating a portal.')
        version = json.loads(cli_package.read_text(encoding='utf-8'))['version']
        scaffold = [npx, '--yes', '--package=@angular/cli@' + version, 'ng']
    subprocess.run(scaffold + ['new', name, '--directory', str(source.relative_to(module)),
                   '--routing', '--style=css', '--ssr=false', '--skip-git', '--defaults',
                   '--skip-install=true'], cwd=module, check=True)
    configure_angular_portal(workspace, source)
    index = source / 'src/index.html'
    if index.is_file():
        index.write_text(index.read_text(encoding='utf-8').replace('<base href="/">',
                         f'<base href="{validate_prefix(prefix)}/">'), encoding='utf-8')
    register_portal(workspace, app, name, prefix, source)
    guide = source / 'README.md'
    existing_guide = guide.read_text(encoding='utf-8') if guide.is_file() else ''
    guide.write_text(existing_guide + '\n\n## Baobab portal integration\n\n'
                     'Import `BaobabApi` from `@baobab/portal-sdk`; shared transport is maintained in the framework, not copied here. '
                     'Use the components of `@baobab/ui-angular` (`<bb-menu>`, `<bb-dialog>` and others) and the `bb-` classes of `@baobab/ui` to look like the rest of Baobab. '
                     'Tailwind v4 is configured through `.postcssrc.json` and `src/styles.css`. '
                     'The CLI builds/stages this app for hosting by the main Baobab server at `' + validate_prefix(prefix) + '/`. '
                     'Run `baobab up` from the framework root. '
                     'The optional `portal dev` command is hot-reload tooling, not a deployed portal server.\n', encoding='utf-8')
    if install:
        install_portal(workspace, app, name, update_lock=True)
    return source


def configure_angular_portal(workspace: Workspace, source: Path) -> None:
    """Link the framework package and configure Tailwind; never copy framework implementation."""
    source = source.resolve()
    sdk = (workspace.root / 'sdk/typescript/portal').resolve()
    if not (sdk / 'package.json').is_file():
        raise ValueError('Framework portal SDK is missing: restore sdk/typescript/portal in the Baobab workspace.')
    package_path = source / 'package.json'
    package = json.loads(package_path.read_text(encoding='utf-8'))
    relative_sdk = Path(os.path.relpath(sdk, source)).as_posix()
    dependencies = package.setdefault('dependencies', {})
    dependencies['@baobab/portal-sdk'] = 'file:' + relative_sdk
    for dependency, folder in [('@baobab/ui', Path('sdk/typescript/ui')), ('@baobab/ui-angular', UI_COMPONENTS)]:
        dependencies[dependency] = 'file:' + Path(os.path.relpath((workspace.root / folder).resolve(), source)).as_posix()
    desk = json.loads((workspace.root / 'desk/package.json').read_text(encoding='utf-8'))['dependencies']
    for dependency in ('@angular/aria', '@angular/cdk'):
        dependencies.setdefault(dependency, desk[dependency])
    development = package.setdefault('devDependencies', {})
    for dependency, version in [('tailwindcss', '^4.1.0'), ('@tailwindcss/postcss', '^4.1.0'), ('postcss', '^8.5.0')]:
        development.setdefault(dependency, version)
    postcss_path = source / '.postcssrc.json'
    postcss = json.loads(postcss_path.read_text(encoding='utf-8')) if postcss_path.is_file() else {'plugins': {}}
    if not isinstance(postcss.get('plugins'), dict):
        raise ValueError('PostCSS plugins must be an object; configure Tailwind manually for this custom workspace.')
    package_path.write_text(json.dumps(package, indent=2) + '\n', encoding='utf-8')
    postcss['plugins'].setdefault('@tailwindcss/postcss', {})
    postcss_path.write_text(json.dumps(postcss, indent=2) + '\n', encoding='utf-8')
    styles = source / 'src/styles.css'
    css = styles.read_text(encoding='utf-8') if styles.is_file() else ''
    missing = [line for package_name, line in SHARED_STYLES
               if not re.search(r'@import\s+[\"\']' + re.escape(package_name) + r'[\"\']', css)]
    if missing:
        imports, rest = re.match(r'((?:\s*@import[^;]*;)*)(.*)', css, re.S).groups()
        styles.write_text((imports.strip() + '\n' if imports.strip() else '') + '\n'.join(missing) + '\n\n' + rest.lstrip(), encoding='utf-8')
    use_one_angular(workspace, source)


def use_one_angular(workspace: Workspace, source: Path) -> None:
    """Linked components must use the portal's own Angular: the build keeps their linked path, and tests bundle them."""
    tests = source / 'tsconfig.spec.json'
    if tests.is_file() and '@baobab/ui-angular' not in tests.read_text(encoding='utf-8'):
        components = Path(os.path.relpath((workspace.root / UI_COMPONENTS / 'dist/public-api').resolve(), source)).as_posix()
        # Angular's own file has comments, so it is edited as text.
        tests.write_text(re.sub(r'("compilerOptions"\s*:\s*\{)', lambda found: found.group(1)
                         + f'\n    "paths": {{"@baobab/ui-angular": ["{components}"]}},', tests.read_text(encoding='utf-8'), count=1), encoding='utf-8')
    path = source / 'angular.json'
    if not path.is_file():
        return
    workspace = json.loads(path.read_text(encoding='utf-8'))
    for project in workspace.get('projects', {}).values():
        build = project.get('architect', project.get('targets', {})).get('build')
        if build:
            build.setdefault('options', {})['preserveSymlinks'] = True
    path.write_text(json.dumps(workspace, indent=2) + '\n', encoding='utf-8')


def build_ui_components(workspace: Workspace, source: Path) -> None:
    """Compile the shared components when the portal uses them and their source changed."""
    package = source / 'package.json'
    if not package.is_file() or '@baobab/ui-angular' not in json.loads(package.read_text(encoding='utf-8')).get('dependencies', {}):
        return
    from baobab_cli.services.prerequisites import resolve_node
    library = workspace.root / UI_COMPONENTS
    built = library / 'dist/public-api.js'
    sources = [library / 'package.json', library / 'tsconfig.json', *library.glob('src/**/*.ts')]
    if built.is_file() and built.stat().st_mtime >= max(path.stat().st_mtime for path in sources):
        return
    desk = workspace.root / 'desk'
    compiler = desk / 'node_modules/@angular/compiler-cli/bundles/src/bin/ngc.js'
    if not compiler.is_file():
        run_npm(['ci'], cwd=desk)
    shutil.rmtree(library / 'dist', ignore_errors=True)
    subprocess.run([resolve_node(), str(compiler), '-p', str(library / 'tsconfig.json')], cwd=desk, check=True)


def test_portal_sdk(workspace: Workspace) -> None:
    from baobab_cli.services.prerequisites import resolve_node
    subprocess.run([resolve_node(), '--test', str(workspace.root / 'sdk/typescript/portal/index.test.cjs')],
                   cwd=workspace.root, check=True)


def portal_source(workspace: Workspace, app: str, name: str) -> tuple[Path, dict]:
    module, portal = find_portal(workspace, app, name)
    source = (module / portal['source']).resolve()
    if not source.is_relative_to(module) or not source.is_dir():
        raise ValueError('Portal source is missing or escapes its app module.')
    return source, portal


def build_portal(workspace: Workspace, app: str, name: str) -> Path:
    source, portal = portal_source(workspace, app, name)
    build_ui_components(workspace, source)
    if not (source / 'node_modules/@angular/cli/bin/ng.js').is_file():
        install_portal(workspace, app, name)
    output = source / 'dist/baobab'
    subprocess.run(angular_command(workspace, source) + ['build', '--base-href', portal['prefix'] + '/',
                   '--output-path', str(output), '--source-map=false'], cwd=source, check=True)
    browser = output / 'browser' if (output / 'browser/index.html').is_file() else output
    return stage_portal(workspace, app, name, browser)


def install_portal(workspace: Workspace, app: str, name: str, update_lock: bool = False) -> None:
    source, _ = portal_source(workspace, app, name)
    if not update_lock and not (source / 'package-lock.json').is_file():
        raise ValueError('Portal package-lock.json is required. Use portal install --update-lock intentionally to create it.')
    # A file dependency is a link to the single framework SDK, not a per-portal copied snapshot.
    run_npm(['install' if update_lock else 'ci', '--install-links=false'], cwd=source)


def build_app_portals(workspace: Workspace, app_id: str) -> list[tuple[str, str]]:
    """Build and stage one app's Angular portals; other portals must already be staged."""
    built = []
    module = module_for(workspace, app_id)
    for portal in load_manifest(module)['portals']:
        source, _ = portal_source(workspace, app_id, portal['id'])
        if (source / 'angular.json').is_file():
            print(f"Building {app_id}/{portal['id']} portal...", flush=True)
            build_portal(workspace, app_id, portal['id'])
            built.append((app_id, portal['id']))
        elif not (module / 'src/main/resources/baobab/portals' / portal['id'] / 'index.html').is_file():
            raise ValueError('Non-Angular portal must be built with its own toolchain and staged before setup.')
    return built


def build_installed_portals(workspace: Workspace) -> list[tuple[str, str]]:
    """Make the setup ordering explicit: dependencies, portal assets, then Java packaging/boot."""
    built = []
    for app in load_installed_apps_state(workspace).apps:
        if app.installed and app.enabled:
            built += build_app_portals(workspace, app.app_id)
    return built


def serve_portal(workspace: Workspace, app: str, name: str, port: int, backend: str) -> None:
    source, portal = portal_source(workspace, app, name)
    if not re.fullmatch(r'https?://[^\s]+', backend):
        raise ValueError('Backend must be an HTTP(S) URL.')
    if not 1024 <= port <= 65535:
        raise ValueError('Choose a local development port between 1024 and 65535.')
    try:
        with urlopen(backend.rstrip('/') + '/actuator/health/readiness', timeout=5) as response:
            if response.status != 200 or json.load(response).get('status') != 'UP':
                raise ValueError('Backend is not ready')
    except (OSError, ValueError) as error:
        raise ValueError('The portal needs a running Baobab backend. Run baobab up first, then portal dev.') from error
    build_ui_components(workspace, source)
    proxy = source / '.baobab-proxy.json'
    proxy.write_text(json.dumps({'/api/**': {'target': backend, 'secure': backend.startswith('https://')},
                                 '/files/**': {'target': backend, 'secure': backend.startswith('https://')}}), encoding='utf-8')
    subprocess.run(angular_command(workspace, source) + ['serve', '--host', '127.0.0.1', '--port', str(port),
                   '--serve-path', portal['prefix'], '--proxy-config', str(proxy)], cwd=source, check=True)
