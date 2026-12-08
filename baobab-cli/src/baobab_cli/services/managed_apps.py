"""Compiled app operations. New installs rehearse; replacement uses guarded upgrades."""
from __future__ import annotations
import json
import os
from pathlib import Path
import re
import shutil
import socket
import subprocess
import tempfile
from uuid import uuid4
import zipfile

from baobab_cli.services import app_dependencies, release, operator, upgrade_safety as safety
from baobab_cli.services.installed_apps_state import load_installed_apps_state, uninstall_installed_app, remove_installed_app, upsert_installed_app


def properties(workspace):
    result = {}
    for line in (workspace.config_dir / 'production.properties').read_text().splitlines():
        if line.strip() and not line.lstrip().startswith('#') and '=' in line:
            key, value = line.split('=', 1); result[key.strip()] = value.strip()
    secrets = workspace.config_dir / 'config/secrets.json'
    values = json.loads(secrets.read_text()) if secrets.exists() else {}
    for key, value in list(result.items()):
        if '${' in value:
            match = re.fullmatch(r'\$\{([A-Z0-9_]+)\}', value)
            if not match or match[1] not in values: raise ValueError('Unsupported managed configuration placeholder.')
            result[key] = values[match[1]]
    return result


def is_installed(workspace, manifest):
    return (workspace.apps_dir / manifest['artifact_id']).exists() or any(
        entry.app_id == manifest['app_id'] for entry in load_installed_apps_state(workspace).apps)


def new_app(workspace, package):
    manifest, files = release.read_bundle(package, 'app')
    if is_installed(workspace, manifest):
        raise ValueError('App already exists. Use `baobab app update` for a newer release; uninstall is not an overwrite shortcut.')
    incoming = json.loads(files['baobab-app.json'])
    app_dependencies.check(app_dependencies.resulting_set(app_dependencies.enabled_manifests(workspace), add=[incoming]),
                           'Install the required apps first. No runtime was stopped.')
    from baobab_cli.services import library_conflicts
    libraries = [name for name in files if name.startswith('lib/') and name.endswith('.jar')]
    try:
        library_conflicts.check_against_framework(libraries, library_conflicts.framework_libraries(workspace), manifest['app_id'])
        library_conflicts.check_against_apps(libraries, library_conflicts.installed_libraries(workspace), manifest['app_id'])
    except ValueError as conflict:
        raise ValueError(f'{conflict} No runtime was stopped.') from None
    return manifest


def cold_snapshot(workspace, output):
    safety.assert_stopped(workspace)
    release.validate_runtime(workspace)
    if output.exists(): raise ValueError('Snapshot output already exists.')
    # Reject nesting into app/storage trees; the default backups root is excluded from recursion.
    if workspace.root in output.resolve().parents and not workspace.backups_dir.resolve() in output.resolve().parents:
        raise ValueError('Use a dedicated backup directory, not an app/storage subdirectory.')
    initial = safety.inventory(workspace.root)
    output.mkdir(parents=True, mode=0o700)
    for relative in initial:
        target = output / 'runtime' / relative
        target.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(workspace.root / relative, target)
    if safety.inventory(workspace.root) != initial: raise ValueError('Runtime changed during cold snapshot; keep writers paused.')
    from baobab_cli.services import secret_keys
    # The site keys travel with the data, outside the file inventory, so restores can always read Secret values.
    keys = secret_keys.copy(workspace.root, output / 'runtime')
    safety.save_json(output / 'snapshot.json', {'format': 'baobab-cold-runtime-v1', 'source': str(workspace.root),
                                              'identity': safety.identity(workspace), 'files': initial,
                                              'secret_key_id': secret_keys.current_id(workspace.root, release.runtime_environment(workspace)),
                                              'secret_keys': keys})
    return output


def h2_location(workspace, config):
    url = config.get('spring.datasource.url', config.get('baobab.datasource.url', ''))
    if not url.startswith('jdbc:h2:file:') or 'INIT=' in url.upper():
        raise ValueError('This local snapshot adapter requires a managed H2 file URL without INIT.')
    if config.get('baobab.datasource.url', url) != url: raise ValueError('Conflicting datasource URLs.')
    base = Path(url[len('jdbc:h2:file:'):].split(';', 1)[0])
    if not base.is_absolute(): base = workspace.root / base
    base = base.resolve()
    if workspace.config_dir.resolve() not in base.parents: raise ValueError('External H2 storage requires its own backup adapter.')
    credentials = {}
    for key, default in (('username', 'sa'), ('password', '')):
        spring = config.get('spring.datasource.' + key)
        baobab = config.get('baobab.datasource.' + key)
        if spring is not None and baobab is not None and spring != baobab:
            raise ValueError('Conflicting datasource credentials.')
        credentials[key] = baobab if baobab is not None else spring if spring is not None else default
    return url, base.relative_to(workspace.root), credentials['username'], credentials['password']


def h2_capture(workspace, url, user, password, output, baseline=None):
    from baobab_cli.services.java_runtime import resolve_java
    # Runtime tools use only supplied JARs. No Maven cache or compiler on the server.
    with tempfile.TemporaryDirectory(prefix='baobab-probe-') as directory:
        with zipfile.ZipFile(workspace.server_dir / 'server.jar') as server:
            for name in server.namelist():
                if name.startswith('BOOT-INF/lib/') and Path(name).name.startswith(('baobab-core-', 'h2-', 'jackson-')) and name.endswith('.jar'):
                    (Path(directory) / Path(name).name).write_bytes(server.read(name))
        environment = {k: v for k, v in os.environ.items() if not k.startswith(('SPRING_', 'BAOBAB_'))}
        environment.update(BAOBAB_PROBE_URL=url, BAOBAB_PROBE_USER=user, BAOBAB_PROBE_PASSWORD=password)
        command = [resolve_java(), '-Duser.timezone=UTC', '-cp', str(Path(directory) / '*'),
                   'com.baobab.core.tools.RuntimeDatabaseProbe', str(output)]
        if baseline: command.append(str(baseline))
        completed = subprocess.run(command, env=environment, capture_output=True, timeout=180)
        if completed.returncode: raise ValueError('Offline H2 evidence capture failed; runtime retained. Verify the database is stopped and this framework supports the probe.')
    return json.loads(output.read_text())


def boot_h2_candidate(workspace, url, user, password):
    from baobab_cli.services.java_runtime import resolve_java, workspace_java_args
    from baobab_cli.services.local_runtime import wait_until_ready
    from baobab_cli.services.load_testing import stop_owned_process
    with socket.socket() as listener:
        listener.bind(('127.0.0.1', 0)); port = listener.getsockname()[1]
    safety.save_json(workspace.state_dir / 'upgrade-maintenance.json', {'phase': 'local-app-rehearsal'})
    log = workspace.config_dir / 'logs/app-rehearsal.log'; log.parent.mkdir(parents=True, exist_ok=True)
    command = [resolve_java(), *workspace_java_args(workspace.root), f'-Dbaobab.bootstrap.workspaceRoot={workspace.root}',
               '-jar', str(workspace.server_dir / 'server.jar'), '--spring.config.additional-location=' + (workspace.config_dir / 'production.properties').as_uri(),
               '--server.address=127.0.0.1', f'--server.port={port}', '--server.servlet.context-path=',
               '--baobab.files.root-path=' + str(workspace.files_dir), '--baobab.bootstrap.workspace=' + str(workspace.config_dir / 'runtime-schema'),
               '--baobab.scheduling.enabled=false', '--spring.task.scheduling.enabled=false']
    for namespace in ('spring.datasource', 'baobab.datasource'):
        command += [f'--{namespace}.url={url}', f'--{namespace}.username={user}',
                    f'--{namespace}.password=${{BAOBAB_APP_DB_PASSWORD}}', f'--{namespace}.driver-class-name=org.h2.Driver']
    environment = {k: v for k, v in os.environ.items() if not k.startswith(('SPRING_', 'BAOBAB_'))}
    environment['BAOBAB_APP_DB_PASSWORD'] = password
    from baobab_cli.services.release import runtime_environment
    site_key = runtime_environment(workspace).get('BAOBAB_SECRET_KEY')
    if site_key: environment['BAOBAB_SECRET_KEY'] = site_key  # The rehearsal copy holds the same encrypted values.
    process = None
    try:
        with log.open('wb') as stream:
            process = subprocess.Popen(command, cwd=workspace.root, env=environment, stdout=stream, stderr=subprocess.STDOUT,
                                       start_new_session=os.name != 'nt', creationflags=subprocess.CREATE_NO_WINDOW if os.name == 'nt' else 0)
        wait_until_ready(f'http://127.0.0.1:{port}/actuator/health/readiness', log, timeout=180, health=True, pid=process.pid)
        safety.assert_http_gated(f'http://127.0.0.1:{port}')
    finally:
        if process is not None: stop_owned_process(process)


def provision_rehearsal(workspace, manifest):
    """Create an empty rehearsal database with the runtime's own role, before anything is stopped."""
    source = safety.postgres_config(workspace)
    if not source.can_create_databases():
        raise ValueError('The configured database role cannot create databases. Ask your DBA for an empty baobab_rehearsal_* '
                         'database and pass --rehearsal-db-url and --rehearsal-db-user. No runtime was stopped.')
    name = 'baobab_rehearsal_' + re.sub('[^a-z0-9]', '_', manifest['app_id'].lower()) + '_' + uuid4().hex[:8]
    target = source.create_database(name)
    print(f'Created rehearsal database {name}; it is dropped after a successful installation.', flush=True)
    return target.url, target.username, target.password, name


def guarded_postgres(workspace, package, *, restart, rehearsal_url, rehearsal_user, rehearsal_password,
                     side_effects_isolated, created_rehearsal, new_app_install, rehearse=True):
    """Back up, rehearse on a copy, compare, apply and accept one app package on a stopped runtime."""
    # Guarded PostgreSQL snapshots must be outside the live runtime.
    # Service users normally cannot create siblings under /srv. Keep this
    # external private rehearsal under /var/tmp on Linux; operators must
    # copy completed backups into their durable/off-host backup storage.
    staging = Path('/var/tmp') if os.name != 'nt' else Path(tempfile.gettempdir())
    output = staging / ('baobab-app-install-' + str(uuid4()))
    print(f'External backup/rehearsal evidence: {output}', flush=True)
    current = safety.identity(workspace)
    contract = {'format': safety.FORMAT, 'policy': 'additive-only', 'side_effects': 'isolated',
                'source': current['fingerprint'], 'from_epoch': current['epoch'], 'to_epoch': current['epoch'] + 1,
                'targets': [{'kind': 'app', 'sha256': safety.digest(package.read_bytes())}]}
    contract_path = workspace.backups_dir / ('contract-' + str(uuid4()) + '.json')
    safety.save_json(contract_path, contract)
    try:
        safety.prepare(workspace, contract_path, [package], output, True, new_app_install=new_app_install)
        if rehearse:
            safety.rehearse(output, rehearsal_url, rehearsal_user, rehearsal_password or '', side_effects_isolated)
        else:
            safety.skip_rehearsal(output)
        safety.apply(workspace, output, True)
        safety.accept(workspace, output, True)
    except BaseException:
        if created_rehearsal:
            print(f'Rehearsal database {created_rehearsal} was kept for inspection; drop it when you are done.', flush=True)
        raise
    if created_rehearsal:
        safety.postgres_config(workspace).drop_database(created_rehearsal)
    if not restart: operator.lifecycle(workspace, 'stop')
    return output


def update_app(workspace, package, *, restart=True, writers_paused=False, rehearsal_url=None, rehearsal_user=None,
               rehearsal_password=None, side_effects_isolated=False):
    """Replace an installed app with a newer release: new migrations and portal builds travel in its ZIP."""
    manifest, files = release.read_bundle(package, 'app')
    if not is_installed(workspace, manifest):
        raise ValueError(f"{manifest['app_id']} is not installed; use `baobab app install`. No runtime was stopped.")
    config = properties(workspace)
    url = config.get('spring.datasource.url', config.get('baobab.datasource.url', ''))
    if not url.startswith('jdbc:postgresql:'):
        raise ValueError('H2 runtimes cannot update an installed app in place, because its changes cannot be rehearsed '
                         'on a matched copy. Use PostgreSQL for anything you will update. No runtime was stopped.')
    if not writers_paused or not side_effects_isolated:
        raise ValueError('App updates require --writers-paused and --side-effects-isolated. No runtime was stopped.')
    if bool(rehearsal_url) != bool(rehearsal_user):
        raise ValueError('Pass both --rehearsal-db-url and --rehearsal-db-user, or neither. No runtime was stopped.')
    installed = workspace.apps_dir / manifest['artifact_id'] / 'release.json'
    old = ({name: (installed.parent / name).read_bytes() for name in json.loads(installed.read_text())['sha256']}
           if installed.is_file() else {})
    try:
        safety.check_library_versions(workspace, [('app', None, package, manifest, files)])
        # The same check runs again in prepare; failing here costs no downtime.
        safety.check_migrations(old, files)
    except ValueError as refused:
        raise ValueError(f'{refused} No runtime was stopped.') from None
    enabled = app_dependencies.enabled_manifests(workspace)
    if any(item['app_id'] == manifest['app_id'] for item in enabled):
        app_dependencies.check(app_dependencies.resulting_set(enabled, add=[json.loads(files['baobab-app.json'])]),
                               'Update the required apps first. No runtime was stopped.')
    release.validate_runtime(workspace)
    created_rehearsal = None
    if not rehearsal_url:
        rehearsal_url, rehearsal_user, rehearsal_password, created_rehearsal = provision_rehearsal(workspace, manifest)
    if restart: operator.lifecycle(workspace, 'stop')
    safety.assert_stopped(workspace)
    return guarded_postgres(workspace, package, restart=restart, rehearsal_url=rehearsal_url,
                            rehearsal_user=rehearsal_user, rehearsal_password=rehearsal_password,
                            side_effects_isolated=side_effects_isolated, created_rehearsal=created_rehearsal,
                            new_app_install=False)


def install_new(workspace, package, *, restart=True, writers_paused=False, rehearsal_url=None, rehearsal_user=None, rehearsal_password=None,
                side_effects_isolated=False, rehearse=True):
    """Install a new app. With rehearse=False the copy rehearsal is skipped; the backup and gated checks still run."""
    manifest = new_app(workspace, package)  # Validate before stopping anything.
    config = properties(workspace)
    url = config.get('spring.datasource.url', config.get('baobab.datasource.url', ''))
    created_rehearsal = None
    if url.startswith('jdbc:postgresql:'):
        if not writers_paused or not side_effects_isolated:
            raise ValueError('New PostgreSQL apps require --writers-paused and --side-effects-isolated. No runtime was stopped.')
        if bool(rehearsal_url) != bool(rehearsal_user):
            raise ValueError('Pass both --rehearsal-db-url and --rehearsal-db-user, or neither. No runtime was stopped.')
    release.validate_runtime(workspace)  # Reject invalid app folders before downtime.
    if url.startswith('jdbc:postgresql:') and not rehearsal_url and rehearse:
        rehearsal_url, rehearsal_user, rehearsal_password, created_rehearsal = provision_rehearsal(workspace, manifest)
    if restart: operator.lifecycle(workspace, 'stop')
    safety.assert_stopped(workspace)
    output = workspace.backups_dir / ('app-install-' + str(uuid4()))
    if url.startswith('jdbc:postgresql:'):
        return guarded_postgres(workspace, package, restart=restart, rehearsal_url=rehearsal_url,
                                rehearsal_user=rehearsal_user, rehearsal_password=rehearsal_password,
                                side_effects_isolated=side_effects_isolated, created_rehearsal=created_rehearsal,
                                new_app_install=True, rehearse=rehearse)
    original_url, relative, user, password = h2_location(workspace, config)
    cold_snapshot(workspace, output)
    before_path = output / 'before.json'
    before = h2_capture(workspace, original_url, user, password, before_path)
    safety.save_json(output / 'database.json', {'kind': 'h2', 'relative': relative.as_posix(), 'baseline': before})
    # Preserve the matched snapshot separately; candidate boot must never mutate it.
    clone_root = output / 'candidate'
    shutil.copytree(output / 'runtime', clone_root)
    candidate = release.runtime_workspace(clone_root, create=True)
    operator.save_settings(candidate, {'manager': 'cli', 'service_sudo': False})
    candidate_url = 'jdbc:h2:file:' + str(clone_root / relative) + (';' + original_url.split(';', 1)[1] if ';' in original_url else '')
    frozen_package = output / 'app.zip'
    shutil.copy2(package, frozen_package)
    if release.read_bundle(frozen_package, 'app')[0] != manifest:
        raise ValueError('App package changed during validation; installation refused.')
    if rehearse:
        with safety.authorized(candidate): release.install_compiled_app(candidate, frozen_package)
        boot_h2_candidate(candidate, candidate_url, user, password)
        after = h2_capture(candidate, candidate_url, user, password, output / 'after.json', before_path)
        safety.assert_preserved(before, after)
    if safety.inventory(workspace.root) != json.loads((output / 'snapshot.json').read_text())['files']:
        raise ValueError('Source changed during rehearsal; installation refused.')
    gate = workspace.state_dir / 'upgrade-maintenance.json'
    safety.save_json(gate, {'phase': 'app-install-applying', 'snapshot': str(output)})
    try:
        with safety.authorized(workspace): release.install_compiled_app(workspace, frozen_package)
        # Verify the real database too, still gated. A successful clone alone is
        # not permission to expose a non-deterministic or failed live migration.
        boot_h2_candidate(workspace, original_url, user, password)
        applied = h2_capture(workspace, original_url, user, password, output / 'applied.json', before_path)
        safety.assert_preserved(before, applied)
        safety.save_json(output / 'installation.json', {'app': manifest['app_id'],
                                                      'status': 'rehearsed-and-installed' if rehearse else 'installed-without-rehearsal',
                                                      'package_sha256': safety.digest(frozen_package.read_bytes()), 'existing_rows_preserved': True})
        gate.unlink()
        if restart: operator.lifecycle(workspace, 'start')
    except BaseException:
        operator.lifecycle(workspace, 'stop')
        safety.save_json(gate, {'phase': 'failed-app-install', 'snapshot': str(output)})
        raise
    return output


def app_entry(workspace, name):
    for entry in load_installed_apps_state(workspace).apps:
        if name in (entry.app_id, entry.artifact_id): return entry
    raise ValueError('Installed app not found.')


def backup_runtime(workspace):
    config = properties(workspace)
    url = config.get('spring.datasource.url', config.get('baobab.datasource.url', ''))
    output = workspace.backups_dir / ('snapshot-' + str(uuid4()))
    if not url.startswith('jdbc:postgresql:'): h2_location(workspace, config)
    cold_snapshot(workspace, output)
    if url.startswith('jdbc:postgresql:'):
        database = safety.postgres_config(workspace)
        database.assert_no_other_clients()
        baseline = database.capture()
        database.dump(output / 'database.dump')
        if database.capture() != baseline: raise ValueError('Database changed during backup. Keep all writers paused.')
        safety.save_json(output / 'database.json', {'kind': 'postgres', 'baseline': baseline,
                          'dump_sha256': safety.digest((output / 'database.dump').read_bytes())})
    else:
        url, relative, user, password = h2_location(workspace, config)
        baseline = h2_capture(workspace, url, user, password, output / 'before.json')
        safety.save_json(output / 'database.json', {'kind': 'h2', 'relative': relative.as_posix(), 'baseline': baseline})
    if safety.inventory(workspace.root) != json.loads((output / 'snapshot.json').read_text())['files']:
        raise ValueError('Runtime/files changed during database backup; keep all writers paused and take a new snapshot.')
    return output


def deactivate(workspace, name, *, remove=False, backup=True, purge=True):
    """Uninstall an app: back up (unless declined), remove all its data, then mark it uninstalled; remove=True also
    archives its files into the backup, or deletes them when there is no backup."""
    safety.assert_stopped(workspace)
    entry = app_entry(workspace, name)
    app_dependencies.check(app_dependencies.resulting_set(app_dependencies.enabled_manifests(workspace), remove={entry.app_id}),
                           'Uninstall the apps that depend on it first.')
    module = workspace.apps_dir / entry.artifact_id
    if module.resolve().parent != workspace.apps_dir.resolve() or module.is_symlink(): raise ValueError('Unmanaged app path.')
    output = backup_runtime(workspace) if backup else None
    if purge:
        from baobab_cli.services import app_purge
        manifest = app_dependencies.module_manifest(module)
        if manifest is None: raise ValueError(f'{entry.app_id} has no manifest; its data cannot be identified.')
        app_purge.purge(workspace, module, manifest)
    previous_state = json.loads((workspace.config_dir / 'installed-apps.json').read_text())
    uninstall_installed_app(workspace, entry.app_id)
    if remove and output is None:
        shutil.rmtree(module)
        remove_installed_app(workspace, entry.app_id)
        return None
    if remove:
        try:
            module.rename(output / 'removed-app')
            remove_installed_app(workspace, entry.app_id)
        except BaseException:
            if not module.exists() and (output / 'removed-app').exists(): (output / 'removed-app').rename(module)
            safety.save_json(workspace.config_dir / 'installed-apps.json', previous_state)
            raise
    return output


def enable(workspace, name):
    safety.assert_stopped(workspace)
    entry = app_entry(workspace, name)
    release.validate_runtime(workspace)
    if entry.installed and entry.enabled: raise ValueError('App is already enabled.')
    manifest = app_dependencies.module_manifest(workspace.apps_dir / entry.artifact_id)
    app_dependencies.check(app_dependencies.resulting_set(app_dependencies.enabled_manifests(workspace), add=[manifest]),
                           'Enable the required apps first.')
    output = backup_runtime(workspace)
    upsert_installed_app(workspace, entry.app_id, entry.artifact_id, enabled=True, installed=True)
    return output


def check_snapshot_keys(snapshot, report):
    """Refuses a snapshot whose Secret values the restored runtime could not read."""
    from baobab_cli.services import secret_keys
    runtime = snapshot / 'runtime'
    secrets = runtime / '.baobab' / 'config' / 'secrets.json'
    saved = json.loads(secrets.read_text()) if secrets.is_file() else {}
    managed = {secret_keys.ENVIRONMENT_VARIABLE: saved[secret_keys.ENVIRONMENT_VARIABLE]} if saved.get(secret_keys.ENVIRONMENT_VARIABLE) else {}
    carried = secret_keys.keyring(runtime)
    missing = [key for key in report.get('secret_keys', []) if key not in carried]
    if missing: raise ValueError(f'Snapshot site keys are missing: {", ".join(missing)}.')
    secret_keys.check(runtime, carried, report.get('secret_key_id'), managed)


def verify_snapshot(snapshot):
    """Checks a runtime snapshot can be restored, without restoring it."""
    snapshot = snapshot.resolve()
    report = json.loads((snapshot / 'snapshot.json').read_text())
    if report.get('format') != 'baobab-cold-runtime-v1': raise ValueError('Unsupported matched snapshot.')
    if safety.inventory(snapshot / 'runtime') != report['files']: raise ValueError('Snapshot files/checksums changed.')
    database = json.loads((snapshot / 'database.json').read_text())
    if database['kind'] == 'postgres' and safety.digest((snapshot / 'database.dump').read_bytes()) != database['dump_sha256']:
        raise ValueError('Database dump changed.')
    checks = [f"Runtime files and {database['kind']} database match their recorded checksums."]
    check_snapshot_keys(snapshot, report)
    checks.append(f"Secret values use site key {report['secret_key_id']}, which the snapshot can supply."
                  if report.get('secret_key_id') else 'No site key was recorded, so none is needed to read it.')
    return checks


def restore_snapshot(snapshot, target, recovery_url=None, recovery_user=None, recovery_password=None):
    snapshot = snapshot.resolve(); target = target.resolve()
    report = json.loads((snapshot / 'snapshot.json').read_text())
    if report.get('format') != 'baobab-cold-runtime-v1': raise ValueError('Unsupported matched snapshot.')
    if target.exists() or snapshot in target.parents: raise ValueError('Restore requires a NEW directory outside the snapshot.')
    if safety.inventory(snapshot / 'runtime') != report['files']: raise ValueError('Snapshot files/checksums changed.')
    check_snapshot_keys(snapshot, report)
    database = json.loads((snapshot / 'database.json').read_text())
    original_config = properties(release.runtime_workspace(snapshot / 'runtime'))
    if database['kind'] == 'postgres':
        from baobab_cli.services.upgrade_postgres import Postgres
        from urllib.parse import urlparse
        if not recovery_url or not urlparse(recovery_url.removeprefix('jdbc:')).path.startswith('/baobab_recovery_'):
            raise ValueError('Supply a separate EMPTY baobab_recovery_* PostgreSQL database.')
        if recovery_url == original_config.get('spring.datasource.url'): raise ValueError('Source database is never a restore target.')
        if safety.digest((snapshot / 'database.dump').read_bytes()) != database['dump_sha256']: raise ValueError('Database dump changed.')
        recovered = Postgres(recovery_url, recovery_user or '', recovery_password or '')
        recovered.restore_empty(snapshot / 'database.dump')
        if recovered.capture() != database['baseline']: raise ValueError('Restored PostgreSQL data differs; do not cut over.')
    shutil.copytree(snapshot / 'runtime', target)
    target.chmod(0o700)
    workspace = release.runtime_workspace(target, create=True)
    recovery_gate = workspace.state_dir / 'upgrade-maintenance.json'
    safety.save_json(recovery_gate, {'phase': 'recovery-unverified', 'snapshot': str(snapshot)})
    config_path = workspace.config_dir / 'production.properties'
    text = config_path.read_text().replace(report['source'], str(target)).replace(Path(report['source']).as_posix(), target.as_posix())
    if database['kind'] == 'postgres':
        for namespace in ('spring.datasource', 'baobab.datasource'):
            text = re.sub(r'(?m)^' + re.escape(namespace) + r'\.url=.*$', namespace + '.url=' + recovery_url, text)
            text = re.sub(r'(?m)^' + re.escape(namespace) + r'\.username=.*$', namespace + '.username=' + (recovery_user or ''), text)
            text = re.sub(r'(?m)^' + re.escape(namespace) + r'\.password=.*$', namespace + '.password=${BAOBAB_DB_PASSWORD}', text)
        secrets = workspace.config_dir / 'config/secrets.json'
        saved = json.loads(secrets.read_text()) if secrets.exists() else {}
        saved['BAOBAB_DB_PASSWORD'] = recovery_password or ''; safety.save_json(secrets, saved)
    config_path.write_text(text)
    operator.save_settings(workspace, {'manager': 'cli', 'service_sudo': False})
    safety.save_json(workspace.state_dir / 'upgrade-epoch.json', {'epoch': report['identity']['epoch']})
    if database['kind'] == 'h2':
        url, _, user, password = h2_location(workspace, properties(workspace))
        actual = h2_capture(workspace, url, user, password, workspace.config_dir / 'restore-evidence.json')
        if actual != database['baseline']: raise ValueError('Restored H2 data differs; do not start it.')
    release.validate_runtime(workspace)
    safety.save_json(workspace.config_dir / 'recovery.json', {'source_snapshot': str(snapshot), 'status': 'restored-and-compared', 'source_untouched': True})
    recovery_gate.unlink()
    return workspace.root
