"""Fail-closed, artifact-bound additive upgrade contracts and recovery evidence."""
from __future__ import annotations
from contextlib import contextmanager
from contextvars import ContextVar
import hashlib
import io
import json
import os
from pathlib import Path
import re
import shutil
import socket
import subprocess
import zipfile
import xml.etree.ElementTree as ET
from urllib.request import urlopen
from urllib.error import HTTPError
from urllib.parse import urlparse
from uuid import uuid4
from baobab_cli.services import upgrade_refreshed

FORMAT = 'baobab-upgrade-v1'
_authorized = ContextVar('baobab_upgrade_authorized_roots', default=())


def digest(data): return hashlib.sha256(data).hexdigest()


def save_json(path, value):
    path.parent.mkdir(parents=True, exist_ok=True)
    pending = path.with_suffix('.pending')
    pending.write_text(json.dumps(value, indent=2, sort_keys=True) + '\n', encoding='utf-8')
    pending.chmod(0o600)
    pending.replace(path)


@contextmanager
def authorized(workspace):
    token = _authorized.set((*_authorized.get(), str(workspace.root)))
    try: yield
    finally: _authorized.reset(token)


def require_mutation_allowed(workspace):
    if str(workspace.root) not in _authorized.get():
        raise ValueError('Existing production releases require a guarded upgrade: use baobab release upgrade.')


def require_app_install_allowed(workspace, artifact):
    properties = workspace.config_dir / 'production.properties'
    configured_db = properties.is_file() and re.search(r'^\s*(?:spring|baobab)\.datasource\.url\s*[=:]', properties.read_text(), re.M)
    if (workspace.apps_dir / artifact).exists() or configured_db or (workspace.state_dir / 'runtime-initialized.json').exists():
        require_mutation_allowed(workspace)


def require_start_allowed(workspace):
    if (workspace.state_dir / 'upgrade-maintenance.json').exists() and str(workspace.root) not in _authorized.get():
        raise ValueError('Upgrade maintenance is active. Verify/accept the guarded upgrade before normal startup.')


def identity(workspace):
    manifests = {str(path.relative_to(workspace.root)): json.loads(path.read_text())
                 for path in [workspace.server_dir / 'release.json', *sorted(workspace.apps_dir.glob('*/release.json'))]
                 if path.is_file()}
    state = workspace.state_dir / 'upgrade-epoch.json'
    return {'fingerprint': digest(json.dumps(manifests, sort_keys=True).encode()),
            'epoch': json.loads(state.read_text())['epoch'] if state.exists() else 0, 'releases': manifests}


def validate_contract(contract, current):
    if not isinstance(contract, dict) or type(contract.get('from_epoch')) is not int:
        raise ValueError('Invalid upgrade contract/starting epoch.')
    if contract.get('format') != FORMAT or contract.get('policy') != 'additive-only' or contract.get('side_effects') != 'isolated':
        raise ValueError('Require an additive-only upgrade contract with isolated side effects.')
    if contract.get('source') != current['fingerprint'] or contract.get('from_epoch') != current['epoch']:
        raise ValueError('Unsupported starting release/app combination or stale upgrade contract.')
    if type(contract.get('to_epoch')) is not int or contract['to_epoch'] != current['epoch'] + 1:
        raise ValueError('Sequential upgrade epochs required; version leaps and downgrades are refused.')
    targets = contract.get('targets')
    if not isinstance(targets, list) or not targets:
        raise ValueError('Upgrade contract has no targets.')
    if any(not isinstance(t, dict) or t.get('kind') not in ('server', 'app') or not isinstance(t.get('sha256'), str)
           or not re.fullmatch('[0-9a-f]{64}', t['sha256']) for t in targets):
        raise ValueError('Each target must bind a compiled package kind and SHA-256.')
    if len({t['sha256'] for t in targets}) != len(targets): raise ValueError('Duplicate upgrade targets.')


def assert_preserved(before, after):
    for key, old in before['tables'].items():
        if key not in after['tables']: raise ValueError(f'Data preservation failed: table missing: {key}')
        new = after['tables'][key]
        for column, descriptor in old['columns'].items():
            if new['columns'].get(column) != descriptor:
                raise ValueError(f'Data preservation failed: column removed/changed: {key}.{column}')
        if not set(old['constraints']).issubset(new['constraints']):
            raise ValueError(f'Data preservation failed: constraint removed/changed: {key}')
        if any(new['rows'].get(row, 0) < count for row, count in old['rows'].items()):
            raise ValueError(f'Data preservation failed: existing row values or duplicate counts changed: {key}')
        for row, entries in old.get('growing', {}).items():
            if not upgrade_refreshed.entries(entries) <= upgrade_refreshed.entries(new.get('growing', {}).get(row)):
                raise ValueError(f'Data preservation failed: a permission was taken away: {key}')
        for scope, value in old.get('counters', {}).items():
            current = new.get('counters', {}).get(scope)
            if type(value) is not int or type(current) is not int or current < value:
                raise ValueError(f'Data preservation failed: naming counter lost or moved backwards: {key}')
    sequences = {(s['schema'], s['name']): s['last'] for s in after.get('sequences', [])}
    for seq in before.get('sequences', []):
        value = sequences.get((seq['schema'], seq['name']))
        if seq['last'] is not None and (value is None or value < seq['last']):
            raise ValueError('Data preservation failed: naming sequence lost or moved backwards.')


def check_migrations(old, new):
    def migrations(files):
        result = {name: data for name, data in files.items() if 'db/changelog/' in name}
        for name, data in files.items():
            if name.endswith('.jar'):
                with zipfile.ZipFile(io.BytesIO(data)) as archive:
                    for member in archive.namelist():
                        if member.endswith('.jar') and member.startswith('BOOT-INF/lib/baobab-core-'):
                            result.update({'core/' + k: v for k, v in migrations({'core.jar': archive.read(member)}).items()})
                        elif member.startswith('db/changelog/'):
                            result['jar/' + member] = archive.read(member)
        return result
    previous, candidate = migrations(old), migrations(new)
    if any(candidate.get(name) != data for name, data in previous.items()):
        raise ValueError('Executed migration history must remain append-only; removal/rewrites refused.')
    for name, data in candidate.items():
        if name in previous: continue
        # An allowlist is safer than guessing every destructive/custom Liquibase extension.
        allowed = {'databaseChangeLog', 'changeSet', 'include', 'includeAll', 'comment',
                   'createTable', 'column', 'constraints', 'addColumn', 'createIndex',
                   'addUniqueConstraint', 'addForeignKeyConstraint', 'addCheckConstraint',
                   'addPrimaryKey', 'createSequence', 'insert', 'preConditions', 'dbms',
                   'tableExists', 'columnExists', 'indexExists', 'foreignKeyConstraintExists',
                   'primaryKeyExists', 'sequenceExists', 'not', 'and', 'or', 'runningAs'}
        if not name.endswith('.xml') or b'<!DOCTYPE' in data.upper():
            raise ValueError('Only known additive XML migrations are supported; raw SQL/other formats are refused.')
        try: tree = ET.fromstring(data)
        except ET.ParseError: raise ValueError('Invalid new migration XML.') from None
        for element in tree.iter():
            tag = element.tag.rsplit('}', 1)[-1]
            namespace = element.tag.split('}', 1)[0].lstrip('{') if '}' in element.tag else ''
            if tag not in allowed or namespace not in ('', 'http://www.liquibase.org/xml/ns/dbchangelog'):
                raise ValueError('Unknown/destructive/custom migration operation refused by additive-only policy.')
            if tag in ('include', 'includeAll'):
                resource = element.get('file' if tag == 'include' else 'path', '')
                if not resource or ':' in resource or '\\' in resource or resource.startswith('/') or '..' in resource.split('/'):
                    raise ValueError('External/escaping migration includes are refused.')


def validate_scratch_url(source, target):
    a, b = urlparse(source.removeprefix('jdbc:')), urlparse(target.removeprefix('jdbc:'))
    if not target.startswith('jdbc:postgresql://') or a.path == b.path or not re.fullmatch('/baobab_rehearsal_[a-zA-Z0-9_]+', b.path):
        raise ValueError('Use a separate, empty baobab_rehearsal_* PostgreSQL database; source DB is never a restore target.')


def postgres_config(workspace):
    from baobab_cli.services.upgrade_postgres import Postgres
    properties = {}
    for line in (workspace.config_dir / 'production.properties').read_text().splitlines():
        if line.strip() and not line.lstrip().startswith('#') and '=' in line:
            key, value = line.split('=', 1); properties[key.strip()] = value.strip()
    secrets_file = workspace.config_dir / 'config/secrets.json'
    secrets = json.loads(secrets_file.read_text()) if secrets_file.is_file() else {}
    def resolve(value):
        if re.fullmatch(r'\$\{[A-Z0-9_]+\}', value):
            key = value[2:-1]
            if key not in secrets: raise ValueError('DB placeholders must resolve from the managed secrets.json.')
            return secrets[key]
        if '${' in value: raise ValueError('Unsupported configuration placeholder.')
        return value
    namespace = 'baobab.datasource' if 'baobab.datasource.url' in properties else 'spring.datasource'
    if not properties.get(namespace + '.url') or not properties.get(namespace + '.username'):
        raise ValueError('Managed production.properties must specify the PostgreSQL URL and username.')
    url = resolve(properties[namespace + '.url'])
    if 'spring.datasource.url' in properties and 'baobab.datasource.url' in properties and resolve(properties['spring.datasource.url']) != url:
        raise ValueError('Conflicting Spring/Baobab datasource configuration.')
    files_root = properties.get('baobab.files.root-path', '.baobab/files')
    if (workspace.root / files_root).resolve() != workspace.files_dir.resolve():
        raise ValueError('External/object file storage needs its own matched snapshot adapter; guarded upgrade refused.')
    return Postgres(url, resolve(properties[namespace + '.username']), resolve(properties.get(namespace + '.password', '')))


def assert_stopped(workspace):
    from baobab_cli.services import operator
    from baobab_cli.services.local_runtime import load_state
    config = operator.settings(workspace)
    if load_state(workspace, 'engine') or (config['manager'] == 'systemd' and operator.systemctl(workspace, config, 'is-active') != 'inactive'):
        raise ValueError('Stop Baobab first. Reverse-proxy maintenance and paused external writers are also required.')


# Site keys are not part of the inventory (the server creates them when it starts); snapshots copy them separately.
EXCLUDED = {'.baobab/backups', '.baobab/releases', '.baobab/logs', '.baobab/state', '.baobab/upgrades', '.baobab/keys'}


def inventory(root):
    result = {}
    for path in sorted(root.rglob('*')):
        relative = path.relative_to(root).as_posix()
        if any(relative == x or relative.startswith(x + '/') for x in EXCLUDED): continue
        if path.is_symlink(): raise ValueError('Symlinked runtime/storage cannot be captured safely by this snapshot adapter.')
        if path.is_file(): result[relative] = digest(path.read_bytes())
    return result


def check_library_versions(workspace, supplied):
    """Refuse packages whose libraries would clash once everything supplied is installed together."""
    import io
    import zipfile
    from baobab_cli.services import library_conflicts
    framework = library_conflicts.framework_libraries(workspace)
    for kind, _, _, _, files in supplied:
        if kind == 'server' and 'server.jar' in files:
            with zipfile.ZipFile(io.BytesIO(files['server.jar'])) as server:
                framework = library_conflicts.versions(
                    n for n in server.namelist() if n.startswith('BOOT-INF/lib/') and n.endswith('.jar'))
    apps = [(manifest['artifact_id'], [n for n in files if n.startswith('lib/') and n.endswith('.jar')])
            for kind, _, _, manifest, files in supplied if kind == 'app']
    installed = library_conflicts.installed_libraries(workspace, excluding={artifact for artifact, _ in apps})
    for artifact, libraries in apps:
        library_conflicts.check_against_framework(libraries, framework, artifact)
        library_conflicts.check_against_apps(libraries, installed, artifact)
        for name, version in library_conflicts.pairs(libraries):
            installed.setdefault(name, (version, artifact))


def prepare(workspace, contract_path, packages, output, writers_paused, *, new_app_install=False):
    from baobab_cli.services import release
    if not writers_paused: raise ValueError('Confirm proxy/jobs/external writers are paused with --writers-paused.')
    if (workspace.state_dir / 'upgrade-maintenance.json').exists():
        raise ValueError('An upgrade is already pending/failed; resolve it or recover before preparing another upgrade.')
    assert_stopped(workspace); release.validate_runtime(workspace)
    current = identity(workspace)
    contract = json.loads(contract_path.read_text()); validate_contract(contract, current)
    expected = {(t['kind'], t['sha256']) for t in contract['targets']}
    supplied = []
    for path in packages:
        with zipfile.ZipFile(path) as archive: kind = json.loads(archive.read('release.json'))['kind']
        manifest, files = release.read_bundle(path, kind)
        supplied.append((kind, digest(path.read_bytes()), path, manifest, files))
    if {(k, h) for k, h, *_ in supplied} != expected or len(supplied) != len(expected):
        raise ValueError('Supplied package identities do not match the supported upgrade contract.')
    # Check the final app set once, so packages upgraded together never fail on an intermediate state.
    from baobab_cli.services import app_dependencies
    from baobab_cli.services.installed_apps_state import load_installed_apps_state
    enabled_apps = app_dependencies.enabled_manifests(workspace)
    enabled = {m['app_id'] for m in enabled_apps}
    known = {entry.app_id for entry in load_installed_apps_state(workspace).apps}
    incoming = [json.loads(files['baobab-app.json']) for kind, _, _, _, files in supplied
                if kind == 'app' and 'baobab-app.json' in files]
    app_dependencies.check(app_dependencies.resulting_set(enabled_apps, add=[m for m in incoming
                           if m['app_id'] in enabled or m['app_id'] not in known]), 'Supply the required app packages together.')
    check_library_versions(workspace, supplied)
    destinations = []
    for kind, _, _, manifest, files in supplied:
        destination = workspace.server_dir if kind == 'server' else workspace.apps_dir / manifest['artifact_id']
        if kind == 'app' and not re.fullmatch(r'[a-z][a-z0-9-]*', manifest.get('artifact_id', '')):
            raise ValueError('Invalid app artifact identifier.')
        if destination in destinations: raise ValueError('Multiple candidate packages target one module.')
        destinations.append(destination)
        old = {n: (destination / n).read_bytes() for n in json.loads((destination / 'release.json').read_text())['sha256']} if (destination / 'release.json').is_file() else {}
        if new_app_install:
            from baobab_cli.services.installed_apps_state import load_installed_apps_state
            if kind != 'app' or destination.exists() or any(
                    entry.app_id == manifest.get('app_id') for entry in load_installed_apps_state(workspace).apps):
                raise ValueError('This operation requires a genuinely new app; replacement must use the upgrade policy.')
            # A first app can bring historical/vendor-specific SQL. It is trusted
            # code, like its Java listeners: restore/rehearse/compare must prove
            # additive effects before live application. Existing release updates
            # still require append-only, statically allowlisted migrations.
        else:
            check_migrations(old, files)
    output = output.resolve()
    if output == workspace.root or workspace.root in output.parents or output.exists():
        raise ValueError('Snapshot output must be a NEW directory outside the runtime.')
    database = postgres_config(workspace); database.assert_no_other_clients()
    baseline = database.capture()
    source_files = inventory(workspace.root)
    output.mkdir(parents=True, mode=0o700); output.chmod(0o700)
    # Preserve all managed files and current artifacts. No symlinks or backup recursion.
    for name in source_files:
        target = output / 'runtime' / name; target.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(workspace.root / name, target)
    from baobab_cli.services import secret_keys
    secret_keys.copy(workspace.root, output / 'runtime')  # Rehearsal and recovery must read Secret values.
    copied = []
    for index, (kind, _, path, _, _) in enumerate(supplied):
        target = output / f'candidate-{index}-{kind}.zip'; shutil.copy2(path, target); copied.append(target.name)
    database.dump(output / 'database.dump')
    if inventory(workspace.root) != source_files or database.capture() != baseline:
        raise ValueError('Source changed while taking the matched snapshot. Do not use it; writers must remain paused.')
    report = {'format': FORMAT, 'run_id': str(uuid4()), 'phase': 'prepared', 'source_root': str(workspace.root),
              'source_database_url': database.url,
              'source_identity': current, 'contract': contract, 'baseline': baseline, 'source_files': source_files,
              'new_app_install': new_app_install,
              'packages': copied, 'dump_sha256': digest((output / 'database.dump').read_bytes())}
    save_json(output / 'upgrade.json', report)
    return output


def load_snapshot(output):
    report = json.loads((output / 'upgrade.json').read_text())
    if report.get('format') != FORMAT or digest((output / 'database.dump').read_bytes()) != report['dump_sha256']:
        raise ValueError('Snapshot format/checksum mismatch.')
    if inventory(output / 'runtime') != report['source_files']:
        raise ValueError('Matched runtime/config/files snapshot was modified.')
    for name in report['packages']:
        # Package order is separately checked as a set; do not infer contracts from list order.
        if not re.fullmatch(r'candidate-\d+-(?:server|app)\.zip', name): raise ValueError('Unsafe snapshot package path.')
    actual = {digest((output / name).read_bytes()) for name in report['packages']}
    if actual != {t['sha256'] for t in report['contract']['targets']}: raise ValueError('Candidate package changed.')
    return report


def restore(output, target, recovery_url, recovery_user, recovery_password):
    from baobab_cli.services.release import runtime_workspace
    from baobab_cli.services.upgrade_postgres import Postgres
    report = load_snapshot(output)
    target = target.resolve()
    if target.exists() or target == output or output in target.parents or target in output.parents:
        raise ValueError('Recovery runtime must be a NEW directory outside the matched snapshot.')
    # Recovery must also work when the original host/runtime has been lost.
    source_url = report['source_database_url']
    parsed = urlparse(recovery_url.removeprefix('jdbc:'))
    if not recovery_url.startswith('jdbc:postgresql://') or not re.fullmatch('/baobab_recovery_[a-zA-Z0-9_]+', parsed.path) or parsed.path == urlparse(source_url.removeprefix('jdbc:')).path:
        raise ValueError('Recovery requires a separate EMPTY baobab_recovery_* DB; never the source database.')
    database = Postgres(recovery_url, recovery_user, recovery_password)
    database.restore_empty(output / 'database.dump')
    if database.capture() != report['baseline']:
        raise ValueError('Recovery DB integrity differs from matched backup; do not cut over.')
    shutil.copytree(output / 'runtime', target)
    target.chmod(0o700)
    runtime = runtime_workspace(target, create=True)
    properties = runtime.config_dir / 'production.properties'
    relocated = properties.read_text().replace(report['source_root'], target.as_posix()).replace(Path(report['source_root']).as_posix(), target.as_posix())
    lines = [line for line in relocated.splitlines()
             if not line.startswith(('spring.datasource.', 'baobab.datasource.'))]
    for namespace in ('spring.datasource', 'baobab.datasource'):
        lines += [f'{namespace}.url={recovery_url}', f'{namespace}.username={recovery_user}',
                  namespace + '.password=${BAOBAB_UPGRADE_RECOVERY_PASSWORD}', namespace + '.driver-class-name=org.postgresql.Driver']
    properties.write_text('\n'.join(lines) + '\n')
    secrets_file = runtime.config_dir / 'config/secrets.json'
    secrets = json.loads(secrets_file.read_text()) if secrets_file.exists() else {}
    secrets['BAOBAB_UPGRADE_RECOVERY_PASSWORD'] = recovery_password
    save_json(secrets_file, secrets)
    save_json(runtime.config_dir / 'operator.json', {'manager': 'cli', 'service': 'baobab.service', 'port': 8082, 'context_path': '/baobab'})
    save_json(runtime.state_dir / 'upgrade-epoch.json', {'epoch': report['source_identity']['epoch']})
    # Leave restored runtime stopped; DBA restores ownership/grants and operator verifies before cutover.
    save_json(target / 'recovery.json', {'snapshot': str(output), 'status': 'restored-and-compared', 'source_untouched': True})
    return target


def install_candidates(workspace, output, report):
    from baobab_cli.services import release
    with authorized(workspace):
        for name in sorted(report['packages'], key=lambda x: ('server' not in x, x)):
            if name.endswith('-server.zip'): release.setup_runtime(output / name, workspace.root)
            else: release.install_compiled_app(workspace, output / name)


def run_candidate(workspace, database, report, timeout=180):
    from baobab_cli.services.java_runtime import resolve_java, workspace_java_args
    from baobab_cli.services.local_runtime import wait_until_ready
    from baobab_cli.services.load_testing import stop_owned_process
    with socket.socket() as listener:
        listener.bind(('127.0.0.1', 0)); port = listener.getsockname()[1]
    log = workspace.config_dir / 'logs/upgrade-probe.log'; log.parent.mkdir(parents=True, exist_ok=True)
    maintenance = workspace.state_dir / 'upgrade-maintenance.json'
    if not maintenance.exists(): save_json(maintenance, {'phase': 'rehearsal'})
    args = [resolve_java(), *workspace_java_args(workspace.root), f'-Dbaobab.bootstrap.workspaceRoot={workspace.root}',
            '-jar', str(workspace.server_dir / 'server.jar'),
            '--spring.config.additional-location=' + (workspace.config_dir / 'production.properties').as_uri(),
            '--server.address=127.0.0.1', f'--server.port={port}', '--server.servlet.context-path=',
            '--baobab.scheduling.enabled=false', '--spring.task.scheduling.enabled=false',
            '--baobab.files.root-path=' + str(workspace.files_dir),
            '--baobab.runtime.mode=live', '--baobab.runtime.allow-core-document-authoring=false',
            '--baobab.security.seed-demo-users=false', '--baobab.security.development-actor-auth-enabled=false',
            '--spring.h2.console.enabled=false']
    for namespace in ('spring.datasource', 'baobab.datasource'):
        args += [f'--{namespace}.url={database.url}', f'--{namespace}.username={database.environment["PGUSER"]}',
                 f'--{namespace}.password=${{BAOBAB_UPGRADE_DB_PASSWORD}}', f'--{namespace}.driver-class-name=org.postgresql.Driver']
    environment = {k: v for k, v in os.environ.items() if not k.startswith(('SPRING_', 'BAOBAB_'))}
    environment['BAOBAB_UPGRADE_DB_PASSWORD'] = database.environment['PGPASSWORD']
    process = None
    try:
        with log.open('wb') as stream:
            process = subprocess.Popen(args, cwd=workspace.root, env=environment, stdout=stream, stderr=subprocess.STDOUT,
                                       start_new_session=os.name != 'nt', creationflags=subprocess.CREATE_NO_WINDOW if os.name == 'nt' else 0)
        wait_until_ready(f'http://127.0.0.1:{port}/actuator/health/readiness', log, timeout=timeout, health=True, pid=process.pid)
        assert_http_gated(f'http://127.0.0.1:{port}')
    finally:
        if process is not None: stop_owned_process(process)
    assert_preserved(report['baseline'], database.capture(report['baseline']))


def assert_http_gated(host):
    try:
        with urlopen(host + '/api/document/User', timeout=10): pass
    except HTTPError as error:
        if error.code == 503 and json.load(error).get('error') == 'upgrade_maintenance': return
    raise ValueError('Candidate framework does not enforce upgrade maintenance. Refusing traffic/data safety approval.')


def rehearse(output, scratch_url, scratch_user, scratch_password, side_effects_isolated):
    from baobab_cli.services.release import runtime_workspace
    from baobab_cli.services.upgrade_postgres import Postgres
    report = load_snapshot(output)
    if report['phase'] != 'prepared': raise ValueError('Only a prepared snapshot can be rehearsed; use a fresh scratch DB after failure.')
    if not side_effects_isolated: raise ValueError('Isolate app jobs/notifications/integrations and confirm --side-effects-isolated.')
    source = runtime_workspace(Path(report['source_root']))
    source_db = postgres_config(source)
    validate_scratch_url(source_db.url, scratch_url)
    target_db = Postgres(scratch_url, scratch_user, scratch_password)
    report['phase'] = 'rehearsing'; save_json(output / 'upgrade.json', report)
    try:
        target_db.restore_empty(output / 'database.dump')
        restored = target_db.capture()
        if restored != report['baseline']: raise ValueError('Restored DB differs from source; backup restoration has not been proved.')
        stage_root = output / 'rehearsal'
        shutil.copytree(output / 'runtime', stage_root)
        stage = runtime_workspace(stage_root, create=True)
        from baobab_cli.services import operator
        operator.save_settings(stage, {'manager': 'cli', 'service_sudo': False})
        # Relocate framework-owned absolute paths; production DB is always overridden by both namespaces.
        props = stage.config_dir / 'production.properties'
        props.write_text(props.read_text().replace(report['source_root'], stage.root.as_posix()).replace(Path(report['source_root']).as_posix(), stage.root.as_posix()))
        install_candidates(stage, output, report)
        run_candidate(stage, target_db, report)
        report['phase'] = 'rehearsed'
        report['candidate_identity'] = identity(stage)
    except BaseException:
        report['phase'] = 'rehearsal-failed'; raise
    finally: save_json(output / 'upgrade.json', report)
    return output


def skip_rehearsal(output):
    """The operator chose not to rehearse on a copy. Recorded, so the evidence never claims a rehearsal that did not run."""
    report = load_snapshot(output)
    if report['phase'] != 'prepared': raise ValueError('Only a prepared snapshot can skip its rehearsal.')
    report['phase'] = 'rehearsed'
    report['rehearsal'] = 'skipped by the operator'
    save_json(output / 'upgrade.json', report)
    return output


def apply(workspace, output, writers_paused):
    report = load_snapshot(output)
    if not writers_paused or report['phase'] != 'rehearsed': raise ValueError('Rehearsal must pass and all writers remain paused.')
    assert_stopped(workspace)
    if str(workspace.root) != report['source_root'] or identity(workspace) != report['source_identity'] or inventory(workspace.root) != report['source_files']:
        raise ValueError('Source runtime/config/files changed; take and rehearse a fresh matched snapshot.')
    database = postgres_config(workspace); database.assert_no_other_clients()
    if database.capture() != report['baseline']: raise ValueError('Source DB changed since rehearsal; take a new snapshot.')
    maintenance = workspace.state_dir / 'upgrade-maintenance.json'
    save_json(maintenance, {'phase': 'applying', 'snapshot': str(output), 'run_id': report['run_id']})
    try:
        install_candidates(workspace, output, report)
        run_candidate(workspace, database, report)
        save_json(workspace.state_dir / 'upgrade-epoch.json', {'epoch': report['contract']['to_epoch']})
        save_json(maintenance, {'phase': 'verified', 'snapshot': str(output), 'run_id': report['run_id']})
        report['phase'] = 'verified'
    except BaseException:
        report['phase'] = 'apply-failed'
        save_json(maintenance, {'phase': 'failed', 'snapshot': str(output), 'run_id': report['run_id']})
        raise
    finally: save_json(output / 'upgrade.json', report)
    return output


def accept(workspace, output, writers_paused):
    from baobab_cli.services import operator
    from baobab_cli.services.local_runtime import wait_until_ready
    report = load_snapshot(output)
    maintenance = workspace.state_dir / 'upgrade-maintenance.json'
    state = json.loads(maintenance.read_text())
    if not writers_paused or report['phase'] != 'verified' or state.get('phase') != 'verified' or state.get('run_id') != report['run_id']:
        raise ValueError('Upgrade is not verified; refusing to clear maintenance.')
    assert_stopped(workspace)
    if identity(workspace)['fingerprint'] != report['candidate_identity']['fingerprint']:
        raise ValueError('Candidate artifacts changed after verification.')
    database = postgres_config(workspace); database.assert_no_other_clients()
    assert_preserved(report['baseline'], database.capture(report['baseline']))
    try:
        with authorized(workspace): operator.lifecycle(workspace, 'start')
        config = operator.settings(workspace)
        wait_until_ready(f'http://127.0.0.1:{config["port"]}{config["context_path"]}/actuator/health/readiness',
                         workspace.config_dir / 'logs/upgrade-probe.log', timeout=180, health=True)
        assert_http_gated(f'http://127.0.0.1:{config["port"]}{config["context_path"]}')
        # The real managed service boots with HTTP/jobs still gated, then is checked again.
        assert_preserved(report['baseline'], database.capture(report['baseline']))
    except BaseException:
        try: operator.lifecycle(workspace, 'stop')
        finally:
            report['phase'] = 'accept-failed'; save_json(output / 'upgrade.json', report)
            save_json(maintenance, {'phase': 'failed', 'snapshot': str(output), 'run_id': report['run_id']})
        raise
    report['phase'] = 'accepted'; save_json(output / 'upgrade.json', report)
    maintenance.unlink()
    return 'Accepted; managed runtime is running. Perform business acceptance checks before explicitly releasing proxy/external-writer maintenance.'
