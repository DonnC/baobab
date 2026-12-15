"""Real upgrade/restore verification in an exclusively owned PostgreSQL container.

Only PostgreSQL client transport is replaced: every SQL, dump and restore is real.
Never accepts a production connection or reuses an existing database/container.
"""
from pathlib import Path
import json
import os
import socket
import subprocess
import time
from unittest.mock import patch
from uuid import uuid4

import io
import zipfile

from baobab_cli.services import managed_apps, release, operator, upgrade_safety as upgrade
from baobab_cli.services.postgres_testing import OwnedPostgres
from baobab_cli.services.upgrade_postgres import Postgres


def run_upgrade_test(workspace, baseline_package, candidate_package, app_package=None):
    run_id = str(uuid4())
    root = workspace.config_dir / 'test-runs' / ('upgrade-' + run_id)
    root.mkdir(parents=True, mode=0o700)
    owned = OwnedPostgres(run_id, root)
    report = {'run_id': run_id, 'status': 'running', 'checks': [], 'capacity_test': False}
    upgrade.save_json(root / 'verification.json', report)
    runtime = None
    started = time.monotonic()
    databases = set()

    def transport(database, name, args, timeout=180):
        # Reject accidental routing to any non-owned connection, even in this test adapter.
        if database.environment['PGHOST'] != '127.0.0.1' or int(database.environment['PGPORT']) != owned.details['host_port'] or database.database not in databases:
            raise ValueError('Upgrade test attempted a non-owned database connection')
        arguments = list(args)
        internal = '/tmp/baobab-' + str(uuid4()) + '.dump'
        copied_path = None
        if name == 'pg_dump':
            position = arguments.index('--file') + 1
            copied_path = Path(arguments[position]); arguments[position] = internal
        if name == 'pg_restore':
            owned.command(['cp', arguments[-1], owned.container_id + ':' + internal], timeout=timeout)
            arguments[-1] = internal
        environment = dict(os.environ, PGPASSWORD=owned.password)
        command = ['docker', 'exec', '--env', 'PGPASSWORD', '--env', 'PGHOST=127.0.0.1',
                   '--env', 'PGPORT=5432', '--env', 'PGUSER=baobab_test',
                   '--env', 'PGDATABASE=' + database.database, owned.container_id, name, *arguments]
        try: result = subprocess.run(command, env=environment, capture_output=True, text=True, encoding="utf-8", errors="replace", timeout=timeout)
        except subprocess.TimeoutExpired: raise ValueError('Owned PostgreSQL test client timed out; diagnostics redacted') from None
        if result.returncode:
            # Retain no database output: it may include private record values.
            raise ValueError('Owned PostgreSQL test client failed: ' + name)
        if copied_path:
            owned.command(['cp', owned.container_id + ':' + internal, str(copied_path)], timeout=timeout)
        return result.stdout.strip()

    def sql(database, statement):
        return transport(database, 'psql', ['-X', '-w', '-q', '-A', '-t', '-v', 'ON_ERROR_STOP=1', '-c', statement])

    def check(label, operation, rejected=False):
        try:
            operation()
        except ValueError:
            if not rejected: raise
        else:
            if rejected: raise ValueError('Expected rejection did not occur: ' + label)
        report['checks'].append({'name': label, 'status': 'passed'})
        upgrade.save_json(root / 'verification.json', report)
        print('PASS: ' + label, flush=True)

    try:
        settings = owned.start()
        databases.add(owned.database)
        source = Postgres(settings['baobab.datasource.url'], 'baobab_test', owned.password)
        scratch_name = 'baobab_rehearsal_' + run_id.replace('-', '')
        recovery_name = 'baobab_recovery_' + run_id.replace('-', '')
        app_scratch_name = 'baobab_rehearsal_app_' + run_id.replace('-', '')
        newer_scratch_name = 'baobab_rehearsal_newer_' + run_id.replace('-', '')
        for name in (scratch_name, recovery_name, app_scratch_name, newer_scratch_name):
            sql(source, 'CREATE DATABASE "' + name + '"')
            databases.add(name)
        base_url = source.url.rsplit('/', 1)[0]
        scratch = Postgres(base_url + '/' + scratch_name, 'baobab_test', owned.password)
        recovery = Postgres(base_url + '/' + recovery_name, 'baobab_test', owned.password)
        runtime = release.setup_runtime(baseline_package, root / 'source-runtime')
        if app_package: release.install_compiled_app(runtime, app_package)
        with socket.socket() as listener:
            listener.bind(('127.0.0.1', 0)); port = listener.getsockname()[1]
        operator.save_settings(runtime, {'port': port, 'context_path': '/baobab'})
        bootstrap = runtime.config_dir / 'config/local-bootstrap.json'
        # Public fixture hash; credentials exist only inside this owned disposable DB.
        fixture_hash = '$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy'
        upgrade.save_json(bootstrap, {'admin': fixture_hash, 'test': fixture_hash})
        properties = runtime.config_dir / 'production.properties'
        properties.write_text(properties.read_text() + '\n' + '\n'.join([
            'baobab.scheduling.enabled=false', 'baobab.files.root-path=' + runtime.files_dir.as_posix(),
            'baobab.security.authentication.local.enabled=true',
            'baobab.security.authentication.local.bootstrap-file=' + bootstrap.as_posix(),
            'baobab.security.sessions.storage=jdbc', 'baobab.security.login-rate-limit.storage=jdbc',
            'spring.datasource.url=' + source.url, 'spring.datasource.username=baobab_test',
            'spring.datasource.password=${BAOBAB_UPGRADE_TEST_PASSWORD}',
            'spring.datasource.driver-class-name=org.postgresql.Driver',
            'baobab.datasource.url=' + source.url, 'baobab.datasource.username=baobab_test',
            'baobab.datasource.password=${BAOBAB_UPGRADE_TEST_PASSWORD}',
            'baobab.datasource.driver-class-name=org.postgresql.Driver']) + '\n')
        upgrade.save_json(runtime.config_dir / 'config/secrets.json', {'BAOBAB_UPGRADE_TEST_PASSWORD': owned.password})
        # Direct CLI-managed startup must resolve this runtime's own secrets without a wrapper.
        check('Baseline packaged framework and app boot on fresh PostgreSQL', lambda: operator.lifecycle(runtime, 'start'))
        operator.lifecycle(runtime, 'stop')
        (runtime.files_dir / 'retained-document.txt').write_text('Organisation-owned file: unchanged after upgrade.\n')
        sql(source, """CREATE TABLE upgrade_organisations (id integer PRIMARY KEY, tenant text NOT NULL UNIQUE);
            CREATE TABLE upgrade_records (id bigserial PRIMARY KEY, organisation integer REFERENCES upgrade_organisations(id),
                payload jsonb NOT NULL, approved boolean NOT NULL, credentials bytea NOT NULL);
            CREATE TABLE upgrade_duplicates (value text);
            INSERT INTO upgrade_organisations VALUES (1,'org-alpha'),(2,'org-beta');
            INSERT INTO upgrade_records(organisation,payload,approved,credentials)
              SELECT 1+(i%2),jsonb_build_object('record',i,'notes','Baobab — Zimbabwe','metadata',jsonb_build_object('future',true)),
                     i%2=0,decode('00ff0a','hex') FROM generate_series(1,100) i;
            INSERT INTO upgrade_duplicates VALUES ('same'),('same'),('different');""")
        with patch.object(Postgres, 'command', transport):
            original = source.capture()
            check('Fresh install seeds exactly the two required default users', lambda: assert_two_users(source))
            identity = upgrade.identity(runtime)
            contract = {'format': upgrade.FORMAT, 'policy': 'additive-only', 'side_effects': 'isolated',
                        'source': identity['fingerprint'], 'from_epoch': identity['epoch'], 'to_epoch': identity['epoch'] + 1,
                        'targets': [{'kind': 'server', 'sha256': upgrade.digest(candidate_package.read_bytes())}]}
            contract_file = root / 'contract.json'; upgrade.save_json(contract_file, contract)
            snapshot = root / 'snapshot'
            check('Prepare matched DB/JAR/app/config/media snapshot', lambda: upgrade.prepare(runtime, contract_file, [candidate_package], snapshot, True))
            check('Restore rehearsal boots candidate and preserves populated source rows',
                  lambda: upgrade.rehearse(snapshot, scratch.url, 'baobab_test', owned.password, True))
            check('Rehearsal does not mutate source DB', lambda: assert_equal(original, source.capture()))
            # Additive change is allowed; legacy columns are still projected and compared.
            sql(scratch, 'ALTER TABLE upgrade_records ADD COLUMN extra text; INSERT INTO upgrade_duplicates VALUES (\'new\')')
            check('Additive schema/data accepted', lambda: upgrade.assert_preserved(original, scratch.capture(original)))
            sql(scratch, "UPDATE upgrade_records SET payload='{}' WHERE id=1")
            check('Existing value damage rejected', lambda: upgrade.assert_preserved(original, scratch.capture(original)), True)
            sql(scratch, "DELETE FROM upgrade_duplicates WHERE ctid IN (SELECT ctid FROM upgrade_duplicates WHERE value='same' LIMIT 1)")
            check('Duplicate row deletion rejected', lambda: upgrade.assert_preserved(original, scratch.capture(original)), True)
            sql(scratch, 'ALTER TABLE upgrade_records DROP CONSTRAINT upgrade_records_organisation_fkey')
            check('Constraint loss rejected', lambda: upgrade.assert_preserved(original, scratch.capture(original)), True)
            check('Nonempty restore refused', lambda: scratch.restore_empty(snapshot / 'database.dump'), True)
            check('Apply candidate to paused source and keep maintenance gate', lambda: upgrade.apply(runtime, snapshot, True))
            check('Normal startup blocked until explicit acceptance', lambda: operator.lifecycle(runtime, 'start'), True)
            check('Acceptance boots actual managed runtime gated, then compares again', lambda: upgrade.accept(runtime, snapshot, True))
            operator.lifecycle(runtime, 'stop')
            check('Old source rows still intact after managed restart', lambda: upgrade.assert_preserved(original, source.capture(original)))
            recovered_root = root / 'recovered-runtime'
            check('Matched backup restores old runtime and data into a new recovery target',
                  lambda: upgrade.restore(snapshot, recovered_root, recovery.url, 'baobab_test', owned.password))
            check('Recovered database exactly matches pre-upgrade backup', lambda: assert_equal(original, recovery.capture()))
            check('Recovering does not change upgraded source data', lambda: upgrade.assert_preserved(original, source.capture(original)))
            restored_runtime = release.runtime_workspace(recovered_root)
            with socket.socket() as listener:
                listener.bind(('127.0.0.1', 0)); recovery_port = listener.getsockname()[1]
            operator.save_settings(restored_runtime, {'port': recovery_port})
            try:
                check('Recovered old packaged runtime boots directly via CLI with its new DB secrets',
                      lambda: operator.lifecycle(restored_runtime, 'start'))
            finally: operator.lifecycle(restored_runtime, 'stop')
            check('Recovery startup preserves both credential hashes and populated business fixtures',
                  lambda: assert_recovered_business(original, recovery))
            if app_package:
                check_app_update(root, runtime, app_package, source, base_url + '/' + app_scratch_name,
                                 base_url + '/' + newer_scratch_name, owned.password, original, check, sql)
        report['status'] = 'passed'
    except BaseException as error:
        report['status'] = 'failed'
        report['failure_type'] = type(error).__name__
        raise
    finally:
        cleanup_errors = []
        if runtime is not None:
            try: operator.lifecycle(runtime, 'stop')
            except (ValueError, OSError) as error: cleanup_errors.append(type(error).__name__)
        try: owned.stop()
        except (ValueError, OSError) as error: cleanup_errors.append(type(error).__name__)
        if cleanup_errors:
            report['status'] = 'failed'; report['cleanup_errors'] = cleanup_errors
        report['elapsed_seconds'] = round(time.monotonic() - started, 2)
        upgrade.save_json(root / 'verification.json', report)
        lines = ['# PostgreSQL upgrade verification', '', 'Status: ' + report['status'], '',
                 'Disposable PostgreSQL 16; 100 synthetic business rows, two tenants, JSON metadata, binary values, duplicate rows, FK constraints, framework users/roles/audit and a retained file.',
                 'This is a data-safety regression test, not a load benchmark or production-capacity certification.', '']
        lines += ['- ' + item['name'] + ': passed' for item in report['checks']]
        (root / 'verification.md').write_text('\n'.join(lines) + '\n', encoding='utf-8')
        if cleanup_errors: raise ValueError('Upgrade test cleanup incomplete; inspect its private report before proceeding')
    return root


APP_UPDATE_COLUMN = 'baobab_upgrade_check'


def check_app_update(root, runtime, app_package, source, scratch_url, newer_scratch_url, password, original, check, sql):
    """Run `baobab app update` itself: an edited migration is refused, an additive one applies."""
    def table_of(files):
        metadata = sorted(name for name in files if name.startswith('baobab/metadata/') and name.endswith('.bresource.json'))
        if not metadata: raise ValueError('The app package has no documents to extend')
        return json.loads(files[metadata[0]])['table_name']

    manifest, files = release.read_bundle(app_package, 'app')
    table = table_of(files)
    edited = dict(files)
    changelog = sorted(name for name in files if name.startswith('db/changelog/'))[0]
    edited[changelog] = files[changelog] + b'\n<!-- edited after release -->\n'
    edited['app.jar'] = with_jar_member(files['app.jar'], changelog, edited[changelog])
    edited_package = derived_release(root / 'app-edited-migration.zip', manifest, edited)
    check('App update refuses an edited migration before stopping anything',
          lambda: expect_refusal(lambda: managed_apps.update_app(
              runtime, edited_package, writers_paused=True, side_effects_isolated=True,
              rehearsal_url=scratch_url, rehearsal_user='baobab_test', rehearsal_password=password),
              'No runtime was stopped'))

    name = 'db/changelog/updates/29990101000000_baobab_upgrade_check.xml'
    migration = f"""<?xml version="1.0" encoding="UTF-8"?>
<databaseChangeLog xmlns="http://www.liquibase.org/xml/ns/dbchangelog"
    xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
    xsi:schemaLocation="http://www.liquibase.org/xml/ns/dbchangelog http://www.liquibase.org/xml/ns/dbchangelog/dbchangelog-4.4.xsd">
    <changeSet id="29990101000000-baobab-upgrade-check" author="baobab-test">
        <preConditions onFail="MARK_RAN">
            <not><columnExists tableName="{table}" columnName="{APP_UPDATE_COLUMN}"/></not>
        </preConditions>
        <addColumn tableName="{table}">
            <column name="{APP_UPDATE_COLUMN}" type="varchar(140)"/>
        </addColumn>
    </changeSet>
</databaseChangeLog>
""".encode('utf-8')
    additive = dict(files)
    additive[name] = migration
    additive['app.jar'] = with_jar_member(files['app.jar'], name, migration)
    additive_package = derived_release(root / 'app-additive-migration.zip', manifest, additive)

    def apply_update():
        managed_apps.update_app(runtime, additive_package, writers_paused=True, side_effects_isolated=True,
                                rehearsal_url=scratch_url, rehearsal_user='baobab_test', rehearsal_password=password)
        operator.lifecycle(runtime, 'stop')
    check('App update with an additive migration rehearses, applies and restarts', apply_update)
    check('App update added its column on the live database', lambda: assert_equal(
        1, source.query(f"SELECT count(*) FROM information_schema.columns WHERE table_name = '{table}' "
                          f"AND column_name = '{APP_UPDATE_COLUMN}'")))
    check('App update kept every existing row', lambda: upgrade.assert_preserved(original, source.capture(original)))

    release_files = dict(additive)
    for path in [path for path in additive if path.startswith(('baobab/client-scripts/', 'baobab/web-pages/'))]:
        release_files[path] = next_version(path, additive[path])
    newer = dict(manifest, version='999.0.0')
    release_files['baobab-app.json'] = json.dumps(dict(json.loads(files['baobab-app.json']), version=newer['version'])).encode()
    for path, data in release_files.items():
        if additive.get(path) != data: release_files['app.jar'] = with_jar_member(release_files['app.jar'], path, data)
    newer_package = derived_release(root / 'app-newer-release.zip', newer, release_files)

    def apply_release():
        managed_apps.update_app(runtime, newer_package, writers_paused=True, side_effects_isolated=True,
                                rehearsal_url=newer_scratch_url, rehearsal_user='baobab_test', rehearsal_password=password)
        operator.lifecycle(runtime, 'stop')
    check('App update with a new version, form script and page rehearses, applies and restarts', apply_release)
    check('The database lists the new version', lambda: assert_equal(1, source.query(
        "SELECT count(*) FROM \"tabInstalledApp\" WHERE app_version = '999.0.0'")))
    for kind, table, field in (('client-scripts', 'tabClientScript', 'script'), ('web-pages', 'tabWebPage', 'template')):
        shipped = sum(path.startswith(f'baobab/{kind}/') for path in additive)
        check(f'The database holds the new {kind}', lambda: assert_equal(shipped, source.query(
            f"SELECT count(DISTINCT additional_data->>'{field}') FROM \"{table}\" WHERE additional_data->>'{field}' LIKE '%newer%'")))
    released = source.capture()
    check('The new version kept every existing row', lambda: upgrade.assert_preserved(original, source.capture(original)))
    # Each is undone by the next: only one thing is damaged at a time.
    for label, damage, repair in (
            ('A lost migration record', "UPDATE databasechangelog SET id = id || '-x' WHERE orderexecuted = 1",
             "UPDATE databasechangelog SET id = left(id, -2) WHERE orderexecuted = 1"),
            ('An app switched off', 'UPDATE "tabInstalledApp" SET enabled = NOT enabled', 'UPDATE "tabInstalledApp" SET enabled = NOT enabled'),
            ('A form script that is not the shipped one',
             'UPDATE "tabClientScript" SET additional_data = jsonb_set(additional_data, \'{script}\', to_jsonb(additional_data->>\'script\' || \'//\'))',
             'UPDATE "tabClientScript" SET additional_data = jsonb_set(additional_data, \'{script}\', to_jsonb(left(additional_data->>\'script\', -2)))'),
            ('A permission taken away',
             'UPDATE "tabRolePermission" SET additional_data = jsonb_set(additional_data, \'{actions}\', \'"kept,lost"\')', None)):
        before = released
        sql(source, damage)
        if repair is None:
            before = source.capture()
            sql(source, 'UPDATE "tabRolePermission" SET additional_data = jsonb_set(additional_data, \'{actions}\', \'"kept"\')')
        check(label + ' is rejected', lambda: upgrade.assert_preserved(before, source.capture(before)), True)
        if repair: sql(source, repair)


def next_version(path, data):
    """The same script or page with a visible change, as a new release would ship it."""
    if path.endswith('.js'): return data + b'\n// newer\n'
    page = json.loads(data)
    return json.dumps(dict(page, template=str(page.get('template', '')) + '<!-- newer -->')).encode()


def derived_release(output, manifest, files):
    return release.write_bundle(output, 'app', files, app_id=manifest['app_id'],
                                artifact_id=manifest['artifact_id'], version=manifest['version'])


def with_jar_member(jar, name, data):
    """The JAR keeps its own copy of each changelog; change both, as a real build would."""
    source, target = zipfile.ZipFile(io.BytesIO(jar)), io.BytesIO()
    with zipfile.ZipFile(target, 'w', compression=zipfile.ZIP_DEFLATED) as rebuilt:
        for item in source.infolist():
            if item.filename != name: rebuilt.writestr(item, source.read(item))
        rebuilt.writestr(name, data)
    return target.getvalue()


def expect_refusal(operation, message):
    try:
        operation()
    except ValueError as refused:
        if message not in str(refused): raise ValueError(f'Refused for an unexpected reason: {refused}') from None
        return
    raise ValueError('Expected refusal did not occur')


def assert_equal(expected, actual):
    if expected != actual: raise ValueError('Database snapshot differs')


def assert_two_users(source):
    count = source.query('SELECT count(*) FROM "tabUser" WHERE email IN (\'admin@baobab.local\',\'developer@baobab.local\') AND tenant_id=\'default\'')
    if count != 2: raise ValueError('Expected both required fresh-install users')
    credentials = source.query("SELECT count(*) FROM baobab_auth_credentials WHERE tenant_id='default' AND user_name IN ('admin@baobab.local','developer@baobab.local')")
    if credentials != 2: raise ValueError('Expected both initial local credential hashes')


def assert_recovered_business(before, database):
    # The earlier framework legitimately increments admin audit metadata on startup;
    # separately verify business fixtures and real credentials, not its old bootstrap bug.
    protected = ['public.upgrade_organisations', 'public.upgrade_records', 'public.upgrade_duplicates',
                 'public.baobab_auth_credentials']
    after = database.capture(before)
    for name in protected:
        if before['tables'][name] != after['tables'][name]:
            raise ValueError('Recovery startup changed protected business/credential values')
