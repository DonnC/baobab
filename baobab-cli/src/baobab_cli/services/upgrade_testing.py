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

from baobab_cli.services import release, operator, upgrade_safety as upgrade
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
        for name in (scratch_name, recovery_name):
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
