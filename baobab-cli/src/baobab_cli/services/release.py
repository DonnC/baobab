"""Compiled-only releases. Build on a developer host; install without a build toolchain."""
from __future__ import annotations

import hashlib
import json
import os
import re
import shutil
import subprocess
import tempfile
import zipfile
from pathlib import Path, PurePosixPath
from uuid import uuid4

from baobab_cli.services.app_install import find_app_manifest
from baobab_cli.services.installed_apps_state import upsert_installed_app
from baobab_cli.services.workspace import Workspace

FORMAT = 'baobab-compiled-v1'
MARKER = 'production-runtime.json'
# On the command line, so no configuration file or environment variable can turn them off.
LIVE_ARGUMENTS = ('--baobab.runtime.mode=live', '--baobab.runtime.allow-core-document-authoring=false',
                  '--baobab.security.development-actor-auth-enabled=false', '--baobab.security.seed-demo-users=false',
                  '--spring.h2.console.enabled=false')


def sha(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def safe_name(name: str) -> bool:
    path = PurePosixPath(name)
    return bool(name) and '\\' not in name and ':' not in name and not path.is_absolute() and not any(
        part in ('..', '.') or part.startswith('.') for part in path.parts)


def resource_name(name: str) -> bool:
    return safe_name(name) and (name == 'baobab-app.json' or name.startswith(('baobab/', 'db/'))) and not name.endswith(
        ('.java', '.ts', '.map', '.env', '.key', '.pem'))


def release_file(output: Path, name: str) -> Path:
    """`--output` is a .zip file, or a folder that gets a file called `name`. Refuses to replace a release."""
    output = output.expanduser().resolve()
    if output.is_dir() or output.suffix.lower() != '.zip':
        output = output / f'{name}.zip'
    if output.exists(): raise ValueError(f'Release already exists; choose a new output: {output}')
    return output


def write_bundle(output: Path, kind: str, files: dict[str, bytes], **metadata) -> Path:
    output = output.expanduser().resolve()
    if output.exists(): raise ValueError(f'Release already exists; choose a new output: {output}')
    output.parent.mkdir(parents=True, exist_ok=True)
    manifest = dict(format=FORMAT, kind=kind, **metadata, sha256={name: sha(data) for name, data in files.items()})
    with zipfile.ZipFile(output, 'x', compression=zipfile.ZIP_DEFLATED) as archive:
        archive.writestr('release.json', json.dumps(manifest, indent=2))
        for name, data in sorted(files.items()): archive.writestr(name, data)
    return output


def read_bundle(package: Path, kind: str) -> tuple[dict, dict[str, bytes]]:
    with zipfile.ZipFile(package) as archive:
        names = archive.namelist()
        if len(names) != len(set(names)) or any(not safe_name(name) for name in names):
            raise ValueError('Unsafe or duplicate release paths')
        if 'release.json' not in names: raise ValueError('Production requires a compiled release, not a source ZIP')
        if sum(item.file_size for item in archive.infolist()) > 1024 * 1024 * 1024:
            raise ValueError('Release exceeds the 1 GiB unpacked limit')
        manifest = json.loads(archive.read('release.json'))
        if manifest.get('format') != FORMAT or manifest.get('kind') != kind:
            raise ValueError('Unsupported release format or kind')
        checksums = manifest.get('sha256', {})
        if set(names) != {'release.json', *checksums}: raise ValueError('Release file inventory differs from manifest')
        files = {name: archive.read(name) for name in checksums}
        if any(sha(data) != checksums[name] for name, data in files.items()):
            raise ValueError('Release checksum mismatch')
        allowed = (lambda name: name == 'server.jar' or (name.startswith('desk/') and safe_name(name)
                   and not name.endswith(('.ts', '.java', '.map', '.key', '.pem')))) if kind == 'server' else (
            lambda name: name == 'app.jar' or resource_name(name) or bool(re.fullmatch(r'lib/[^/]+\.jar', name)))
        if not files or any(not allowed(name) for name in files): raise ValueError('Release contains non-runtime files')
        return manifest, files


def package_compiled_app(workspace: Workspace, name: str, output: Path, *, build: bool = True) -> Path:
    manifest = find_app_manifest(workspace, name)
    from baobab_cli.services.app_scaffold import check_author
    try:
        check_author(manifest.author, manifest.author_email, email_required=False)
    except ValueError as error:
        raise ValueError(f"{error.args[0].split(':')[0]}. Set author and author_email in {manifest.manifest_path}.") from error
    module = manifest.manifest_path.parents[3]
    output = release_file(output, f'{manifest.artifact_id}-{manifest.version}')  # Before the build, which takes minutes.
    if build:
        from baobab_cli.services.portals import build_portal, load_manifest
        from baobab_cli.services.maven import build_modules
        from baobab_cli.services.portals import portal_source
        for portal in load_manifest(module)['portals']:
            source, _ = portal_source(workspace, name, portal['id'])
            if (source / 'angular.json').is_file():
                build_portal(workspace, name, portal['id'])
            elif not (module / 'src/main/resources/baobab/portals' / portal['id'] / 'index.html').is_file():
                raise ValueError('Build and stage the non-Angular portal with its own toolchain before release')
        build_modules(workspace, [f'baobab-apps/{manifest.artifact_id}'], runtime_dependencies=True)
    # App manifest versions and Maven parent versions can differ; resolve the Maven filename.
    jar_version = manifest.version
    if (module / 'pom.xml').is_file():
        import xml.etree.ElementTree as ET
        pom = ET.parse(module / 'pom.xml').getroot()
        ns = {'m': 'http://maven.apache.org/POM/4.0.0'}
        jar_version = pom.findtext('m:version', namespaces=ns) or pom.findtext('m:parent/m:version', namespaces=ns) or jar_version
    jar = module / 'target' / f'{manifest.artifact_id}-{jar_version}.jar'
    if not jar.is_file(): raise ValueError(f'Compiled app JAR missing: {jar}')
    files = {'app.jar': jar.read_bytes()}
    with zipfile.ZipFile(jar) as archive:
        for item in archive.infolist():
            if not item.is_dir() and resource_name(item.filename): files[item.filename] = archive.read(item)
    if 'baobab-app.json' not in files: raise ValueError('Compiled JAR has no app manifest')
    packaged_manifest = json.loads(files['baobab-app.json'])
    if packaged_manifest['app_id'] != manifest.app_id or packaged_manifest['version'] != manifest.version:
        raise ValueError('Compiled app manifest does not match source; rebuild')
    portals = json.loads(files.get('baobab/portals.json', b'{"portals":[]}'))
    for portal in portals.get('portals', []):
        if f"baobab/portals/{portal['id']}/index.html" not in files: raise ValueError('Compiled portal is missing')
        portal.pop('source', None)
    if 'baobab/portals.json' in files:
        files['baobab/portals.json'] = json.dumps(portals, indent=2).encode()
    # Framework-provided dependencies must not be loaded twice with competing versions.
    from baobab_cli.services.maven import server_jar_path
    provided = set()
    try:
        with zipfile.ZipFile(server_jar_path(workspace.server_dir)) as server:
            provided = {PurePosixPath(n).name for n in server.namelist() if n.startswith('BOOT-INF/lib/')}
    except ValueError:
        if any((module / 'target/runtime-lib').glob('*.jar')):
            raise ValueError('Build the framework server before packaging app runtime dependencies')
    # Apps this one depends on ship in their own release and share the app classloader at runtime.
    from baobab_cli.services.app_dependencies import dependency_artifacts
    apps = dependency_artifacts(workspace, json.loads(files['baobab-app.json']))
    for dependency in sorted((module / 'target/runtime-lib').glob('*.jar')):
        if any(re.fullmatch(re.escape(artifact) + r'-\d.*\.jar', dependency.name) for artifact in apps): continue
        if dependency.name not in provided: files['lib/' + dependency.name] = dependency.read_bytes()
    from baobab_cli.services import library_conflicts
    library_conflicts.check_against_framework([name for name in files if name.startswith('lib/')],
                                              library_conflicts.versions(provided), manifest.app_id)
    return write_bundle(output, 'app', files, app_id=manifest.app_id, artifact_id=manifest.artifact_id,
                        version=manifest.version)


def package_server(workspace: Workspace, output: Path, *, build: bool = True) -> Path:
    from baobab_cli.services.maven import build_modules, server_jar_path
    from baobab_cli.services.prerequisites import resolve_node
    desk = workspace.config_dir / 'builds/desk'
    if build:
        client = workspace.root / 'desk'
        if not (client / 'node_modules/@angular/cli/bin/ng.js').is_file():
            from baobab_cli.services.node_runtime import run_npm
            if not (client / 'package-lock.json').is_file(): raise ValueError('Desk package-lock.json is required')
            run_npm(['ci'], cwd=client)
        subprocess.run([resolve_node(), str(client / 'node_modules/@angular/cli/bin/ng.js'), 'build',
                        '--configuration=production', '--base-href=/desk-ui/', '--source-map=false',
                        '--output-path', str(desk)], cwd=client, check=True)
        build_modules(workspace, ['baobab-server'])
    jar = server_jar_path(workspace.server_dir)
    browser = desk / 'browser'
    if not (browser / 'index.html').is_file(): raise ValueError('Compiled Desk is missing; run release server with build enabled')
    files = {'server.jar': jar.read_bytes()}
    for path in sorted(browser.rglob('*')):
        if path.is_symlink(): raise ValueError('Desk bundle contains a symbolic link')
        if path.is_file() and path.suffix not in ('.map', '.ts', '.java'):
            files['desk/' + path.relative_to(browser).as_posix()] = path.read_bytes()
    return write_bundle(release_file(output, jar.stem), 'server', files, version=jar.stem)


def replace_file(source: Path, target: Path) -> None:
    """Move source to target, a file or a folder. On Windows a virus scanner can briefly hold a file just written or
    copied, which fails the replace with access denied; wait for it rather than failing the operation."""
    import time
    for attempt in range(20 if os.name == 'nt' else 1):
        try:
            source.replace(target)
            return
        except PermissionError:
            if os.name != 'nt' or attempt == 19: raise
            time.sleep(0.5)


def runtime_workspace(root: Path, *, create: bool = False) -> Workspace:
    root = root.expanduser().resolve()
    if (root / 'pom.xml').exists() or (root / 'baobab-core/src').exists():
        raise ValueError('Production target must be separate from the development workspace')
    config = root / '.baobab'
    if create:
        if root.exists() and any(root.iterdir()) and not (config / MARKER).is_file():
            raise ValueError('Refusing to adopt a non-empty directory without a production-runtime marker')
        for directory in (root / 'baobab-apps', root / 'runtime', config / 'state', config / 'backups', config / 'files'):
            directory.mkdir(parents=True, exist_ok=True)
        (config / MARKER).write_text(json.dumps({'format': FORMAT}) + '\n', encoding='utf-8')
        state = config / 'installed-apps.json'
        if not state.exists(): state.write_text('{"version":1,"apps":[]}\n', encoding='utf-8')
    if not (config / MARKER).is_file(): raise ValueError('Run release setup with a compiled server package first')
    return Workspace(root, root / 'baobab-apps', root / 'unused-core', root / 'runtime', root / 'unused-maven',
                     config, config / 'state', config / 'backups', config / 'files')


def install_compiled_app(workspace: Workspace, package: Path) -> Path:
    from baobab_cli.services.local_runtime import load_state
    from baobab_cli.services import operator
    config = operator.settings(workspace)
    if config['manager'] == 'systemd' and operator.systemctl(workspace, config, 'is-active') != 'inactive':
        raise ValueError('Stop the systemd service before changing installed apps')
    if load_state(workspace, 'engine'): raise ValueError('Stop the runtime before changing installed apps')
    manifest, files = read_bundle(package, 'app')
    artifact = manifest.get('artifact_id', '')
    if not re.fullmatch(r'[a-z][a-z0-9-]*', artifact): raise ValueError('Invalid artifact identifier')
    from baobab_cli.services.upgrade_safety import require_app_install_allowed
    require_app_install_allowed(workspace, artifact)
    app_manifest = json.loads(files.get('baobab-app.json', b'{}'))
    if any(app_manifest.get(key) != manifest.get(key) for key in ('app_id', 'artifact_id', 'version')):
        raise ValueError('App identity differs from release identity')
    if 'app.jar' not in files: raise ValueError('Release has no app JAR')
    # Do not trust that the outer manifest proves the JAR's identity.
    import io
    with zipfile.ZipFile(io.BytesIO(files['app.jar'])) as jar:
        embedded = json.loads(jar.read('baobab-app.json'))
        if any(embedded.get(key) != manifest.get(key) for key in ('app_id', 'artifact_id', 'version')):
            raise ValueError('JAR identity differs from release identity')
    target = workspace.apps_dir / artifact
    with tempfile.TemporaryDirectory(prefix='install-', dir=workspace.config_dir) as temporary:
        staged = Path(temporary) / artifact; staged.mkdir()
        for name, data in files.items():
            path = staged / name; path.parent.mkdir(parents=True, exist_ok=True); path.write_bytes(data)
        (staged / 'release.json').write_text(json.dumps(manifest, indent=2), encoding='utf-8')
        previous = workspace.config_dir / 'releases' / str(uuid4()) / artifact
        if target.exists():
            previous.parent.mkdir(parents=True); replace_file(target, previous)
        try:
            replace_file(staged, target)
            upsert_installed_app(workspace, manifest['app_id'], artifact)
        except BaseException:
            if target.exists(): replace_file(target, Path(temporary) / 'failed')
            if previous.exists(): replace_file(previous, target)
            raise
    return target


def setup_runtime(package: Path, root: Path) -> Workspace:
    manifest, files = read_bundle(package, 'server')
    # Refuse before creating/re-writing even the runtime marker.
    if (root.expanduser().resolve() / 'runtime/server.jar').exists():
        from baobab_cli.services.upgrade_safety import require_mutation_allowed
        require_mutation_allowed(runtime_workspace(root))
    workspace = runtime_workspace(root, create=True)
    from baobab_cli.services import operator
    config = operator.settings(workspace)
    if config['manager'] == 'systemd' and operator.systemctl(workspace, config, 'is-active') != 'inactive':
        raise ValueError('Stop the systemd service before upgrading the server')
    from baobab_cli.services.local_runtime import load_state
    if load_state(workspace, 'engine'): raise ValueError('Stop the runtime before upgrading the server')
    target = workspace.server_dir / 'server.jar'
    if target.exists():
        from baobab_cli.services.upgrade_safety import require_mutation_allowed
        require_mutation_allowed(workspace)
        backup = workspace.config_dir / 'releases' / str(uuid4()); backup.mkdir(parents=True)
        shutil.copytree(workspace.server_dir, backup / 'server')
    temporary = target.with_suffix('.pending'); temporary.write_bytes(files['server.jar']); replace_file(temporary, target)
    for name, data in files.items():
        if name == 'server.jar': continue
        path = workspace.server_dir / name; path.parent.mkdir(parents=True, exist_ok=True); path.write_bytes(data)
    (workspace.server_dir / 'release.json').write_text(json.dumps(manifest, indent=2), encoding='utf-8')
    config = workspace.config_dir / 'production.properties'
    if not config.exists():
        config.write_text('baobab.runtime.mode=live\nbaobab.runtime.allow-core-document-authoring=false\n'
                          'baobab.security.development-actor-auth-enabled=false\nbaobab.security.seed-demo-users=false\n'
                          'spring.h2.console.enabled=false\n', encoding='utf-8')
    return workspace


def include_apps(workspace: Workspace, packages: list[Path]) -> None:
    """Put apps in a runtime that has never started, so there is no data to protect."""
    from baobab_cli.services import app_dependencies
    for package in packages: install_compiled_app(workspace, package)
    app_dependencies.check(app_dependencies.enabled_manifests(workspace))


def write_launch_file(workspace: Workspace, path: Path) -> None:
    """The Java arguments that start this runtime with its apps' libraries, for `java @file`."""
    from baobab_cli.services.app_classpath import server_launch_arguments
    arguments = [f'-Dbaobab.bootstrap.workspaceRoot={workspace.root}',
                 *server_launch_arguments(workspace, workspace.server_dir / 'server.jar'), *LIVE_ARGUMENTS]
    quoted = ['"' + argument.replace('\\', '\\\\').replace('"', '\\"') + '"' for argument in arguments]
    path.write_text('\n'.join(quoted) + '\n', encoding='utf-8')


def validate_runtime(workspace: Workspace) -> None:
    """Refuse source installs and modified compiled artifacts before starting Java."""
    server_manifest = workspace.server_dir / 'release.json'
    if not server_manifest.is_file(): raise ValueError('Compiled server release manifest is missing')
    server_files = json.loads(server_manifest.read_text(encoding='utf-8')).get('sha256', {})
    if not server_files or any(not safe_name(name) or not (workspace.server_dir / name).is_file()
           or sha((workspace.server_dir / name).read_bytes()) != digest for name, digest in server_files.items()):
        raise ValueError('Server release checksum mismatch')
    for module in workspace.apps_dir.iterdir():
        if not module.is_dir(): continue
        manifest = module / 'release.json'
        if not manifest.is_file() or (module / 'src').exists() or (module / 'pom.xml').exists():
            raise ValueError(f'Production refuses a source or unverified app directory: {module}')
        inventory = json.loads(manifest.read_text(encoding='utf-8')).get('sha256', {})
        if not inventory or any(not safe_name(name) or not (module / name).is_file() or sha((module / name).read_bytes()) != digest
               for name, digest in inventory.items()):
            raise ValueError(f'Installed release checksum mismatch: {module}')


def runtime_environment(workspace: Workspace) -> dict[str, str]:
    """Resolve the selected runtime's secrets, even when invoked without an installer wrapper."""
    environment = dict(os.environ)
    path = workspace.config_dir / 'config/secrets.json'
    if path.exists():
        secrets = json.loads(path.read_text(encoding='utf-8'))
        if not isinstance(secrets, dict) or any(not isinstance(key, str) or not re.fullmatch('[A-Z][A-Z0-9_]*', key)
               or not isinstance(value, str) or '\x00' in value for key, value in secrets.items()):
            raise ValueError('Invalid managed secrets structure; diagnostics redacted.')
        environment.update(secrets)
    return environment


def start_runtime(workspace: Workspace, port: int = 8081, timeout: int = 180) -> str:
    from baobab_cli.services.upgrade_safety import require_start_allowed
    require_start_allowed(workspace)
    from baobab_cli.services.java_runtime import resolve_java, workspace_java_args
    from baobab_cli.services.engine_runtime import write_engine_state, stop_engine
    from baobab_cli.services.local_runtime import load_state, assert_port_free, wait_until_ready
    if load_state(workspace, 'engine'): raise ValueError('Runtime is already running')
    assert_port_free(port)
    jar = workspace.server_dir / 'server.jar'
    if not jar.is_file(): raise ValueError('Compiled server JAR is missing')
    validate_runtime(workspace)
    config = workspace.config_dir / 'production.properties'
    log = workspace.config_dir / 'logs/engine.out.log'; log.parent.mkdir(parents=True, exist_ok=True)
    from baobab_cli.services import operator
    prefix = operator.settings(workspace)['context_path']
    from baobab_cli.services.app_classpath import server_launch_arguments
    command = [resolve_java(), *workspace_java_args(workspace.root), f'-Dbaobab.bootstrap.workspaceRoot={workspace.root}',
               *server_launch_arguments(workspace, jar), f'--spring.config.additional-location={config.as_uri()}',
               '--server.address=127.0.0.1', f'--server.port={port}', f'--server.servlet.context-path={prefix}', *LIVE_ARGUMENTS]
    # From this point even a failed boot may have touched a default/implicit database.
    from baobab_cli.services.upgrade_safety import save_json
    save_json(workspace.state_dir / 'runtime-initialized.json', {'started': True})
    environment = runtime_environment(workspace)
    with log.open('ab') as output:
        process = subprocess.Popen(command, cwd=workspace.root, stdout=output, stderr=subprocess.STDOUT,
                                   env=environment,
                                   creationflags=subprocess.CREATE_NO_WINDOW if os.name == 'nt' else 0,
                                   start_new_session=os.name != 'nt')
    write_engine_state(workspace, pid=process.pid, command=' '.join(command), jar_path=jar, log_path=log)
    host = f'http://127.0.0.1:{port}{prefix}'
    try: wait_until_ready(host + '/actuator/health/readiness', log, timeout=timeout, health=True, pid=process.pid)
    except BaseException:
        stop_engine(workspace, process.pid); raise
    return host


def stop_runtime(workspace: Workspace) -> None:
    from baobab_cli.services.local_runtime import load_state, assert_owned
    from baobab_cli.services.engine_runtime import stop_engine
    state = load_state(workspace, 'engine')
    if state:
        assert_owned(state, str(workspace.server_dir / 'server.jar'))
        stop_engine(workspace, state['pid'])
