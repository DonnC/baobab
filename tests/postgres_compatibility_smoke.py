"""Real client/server probe and dump/restore matrix; only fresh owned containers.

Run with the CLI virtualenv Python and a new --output directory. This does not
accept connection strings and cannot target an existing business database.
"""
import argparse
import json
import os
from pathlib import Path
import subprocess
import sys
from unittest.mock import patch
from uuid import uuid4

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / 'baobab-cli/src'))
from baobab_cli.services.postgres_testing import OwnedPostgres
from baobab_cli.services.upgrade_postgres import Postgres


def verify(major, root):
    root.mkdir()
    owned = OwnedPostgres(str(uuid4()), root)
    owned.IMAGE = 'postgres:' + major + '-alpine'
    databases = set()
    report = {'major': major, 'status': 'running', 'checks': [], 'capacity_test': False}

    def transport(database, name, args, timeout=180):
        if (database.environment['PGHOST'] != '127.0.0.1' or
                int(database.environment['PGPORT']) != owned.details['host_port'] or database.database not in databases):
            raise ValueError('Non-owned database transport refused')
        arguments = list(args)
        internal = '/tmp/baobab-' + str(uuid4()) + '.dump'
        copied = None
        if name == 'pg_dump':
            index = arguments.index('--file') + 1
            copied = Path(arguments[index]); arguments[index] = internal
        if name == 'pg_restore':
            owned.command(['cp', arguments[-1], owned.container_id + ':' + internal], timeout=timeout)
            arguments[-1] = internal
        command = ['docker', 'exec', '--env', 'PGPASSWORD', '--env', 'PGHOST=127.0.0.1', '--env', 'PGPORT=5432',
                   '--env', 'PGUSER=baobab_test', '--env', 'PGDATABASE=' + database.database, owned.container_id, name, *arguments]
        result = subprocess.run(command, env=dict(os.environ, PGPASSWORD=owned.password),
                                capture_output=True, text=True, timeout=timeout)
        if result.returncode: raise ValueError('Owned client operation failed: ' + name + '; diagnostics redacted')
        if copied: owned.command(['cp', owned.container_id + ':' + internal, str(copied)], timeout=timeout)
        return result.stdout.strip()

    def check(name, condition):
        if not condition: raise ValueError('Compatibility check failed: ' + name)
        report['checks'].append(name)

    try:
        settings = owned.start()
        report['server_version'] = owned.details['version']
        report['client_version'] = owned.command(['exec', owned.container_id, 'psql', '--version'])
        report['image_id'] = owned.details['image_id']
        databases.add(owned.database)
        source = Postgres(settings['baobab.datasource.url'], 'baobab_test', owned.password)
        target_name = 'baobab_rehearsal_' + owned.run_id.replace('-', '')
        transport(source, 'psql', ['-X', '-w', '-v', 'ON_ERROR_STOP=1', '-c', 'CREATE DATABASE "' + target_name + '"'])
        databases.add(target_name)
        target = Postgres(source.url.rsplit('/', 1)[0] + '/' + target_name, 'baobab_test', owned.password)
        transport(source, 'psql', ['-X', '-w', '-v', 'ON_ERROR_STOP=1', '-c',
            "CREATE TABLE compatibility_records(id integer PRIMARY KEY, payload jsonb NOT NULL, token bytea); "
            "INSERT INTO compatibility_records VALUES (1, '{\"synthetic\":true}', decode('010203','hex'))"])
        legacy = transport(source, 'psql', ['-X', '-w', '-q', '-A', '-t', '-v', 'ON_ERROR_STOP=1', '-c',
            "BEGIN ISOLATION LEVEL REPEATABLE READ READ ONLY; SET LOCAL TIME ZONE 'UTC'; SELECT 1; COMMIT"])
        report['legacy_single_request_returns_empty'] = legacy == ''
        if major == '14': check('original PostgreSQL 14 empty-output defect reproduced', legacy == '')
        with patch.object(Postgres, 'command', transport):
            check('numeric JSON result survives COMMIT', source.query('SELECT 1') == 1)
            state = source.query("SELECT jsonb_build_object('readonly', current_setting('transaction_read_only'), "
                                 "'isolation', current_setting('transaction_isolation'), 'zone', current_setting('TimeZone'))")
            check('same connection retains read-only repeatable-read and UTC',
                  state == {'readonly': 'on', 'isolation': 'repeatable read', 'zone': 'UTC'})
            try: source.query('CREATE TABLE forbidden_probe_write(id integer)')
            except ValueError: pass
            else: raise ValueError('Probe unexpectedly permitted a write')
            check('write probe refused and no table created', source.query(
                "SELECT count(*) FROM pg_tables WHERE tablename='forbidden_probe_write'") == 0)
            source.assert_no_other_clients()
            before = source.capture()
            check('schema constraints and synthetic JSON/binary rows captured', 'public.compatibility_records' in before['tables'])
            dump = root / 'database.dump'
            source.dump(dump)
            target.restore_empty(dump)
            check('real dump and empty-database restore preserve snapshot', target.capture() == before)
            try: target.restore_empty(dump)
            except ValueError: pass
            else: raise ValueError('Nonempty restore was not refused')
            check('second restore refused without changing source', source.capture() == before)
        report['status'] = 'passed'
    except Exception as error:
        report['status'] = 'failed'
        report['failure_type'] = type(error).__name__
    finally:
        try:
            owned.stop()
            report['owned_container_removed'] = True
        except Exception as error:
            report['status'] = 'failed'; report['cleanup_failure_type'] = type(error).__name__
        (root / 'verification.json').write_text(json.dumps(report, indent=2) + '\n')
    return report


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--output', type=Path, required=True)
    parser.add_argument('--majors', nargs='+', choices=['14', '15', '16', '17', '18'], default=['14', '15', '16', '17', '18'])
    args = parser.parse_args()
    root = args.output.resolve()
    root.mkdir(parents=True, exist_ok=False)
    reports = []
    for major in dict.fromkeys(args.majors):
        report = verify(major, root / major)
        reports.append(report)
        print('PostgreSQL ' + major + ': ' + report['status'], flush=True)
    (root / 'verification.json').write_text(json.dumps({'scope': 'client/server integrity probes and dump/restore; not full framework or capacity certification',
        'results': reports, 'source_user_database_touched': False}, indent=2) + '\n')
    if any(report['status'] != 'passed' for report in reports): raise SystemExit(1)


if __name__ == '__main__': main()
