"""CLI-only disposable H2/PostgreSQL check: boot empty core, add Task, back up, remove, restore.

Run with the CLI virtualenv Python. Output must be a NEW dedicated directory.
Never points at an existing installation or external database.
"""
import argparse
import hashlib
import json
import os
from pathlib import Path
import socket
import subprocess
import sys
import time
from uuid import uuid4
from unittest.mock import patch
from contextlib import ExitStack
from urllib.error import HTTPError
from urllib.request import Request, urlopen

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / 'baobab-cli/src'))
PASSWORD = 'Baobab-Disposable-20261015!'
# Public disposable-test fixture only, never installed in a user runtime.
HASH = '$2y$10$kj9OqVpzvYk9zpROwgzX0uqakzC1MLAV1WStLS0XZ7IFCh1bnDksK'


def main():
    if hasattr(sys.stdout, 'reconfigure'): sys.stdout.reconfigure(encoding='utf-8')
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--server', type=Path, required=True)
    parser.add_argument('--app', type=Path, required=True)
    parser.add_argument('--output', type=Path, required=True)
    parser.add_argument('--database', choices=['h2', 'postgres'], default='h2')
    parser.add_argument('--postgres-major', choices=['14', '15', '16', '17', '18'], default='16')
    args = parser.parse_args()
    output = args.output.resolve()
    if output.exists(): raise ValueError('Use a fresh verification directory.')
    output.mkdir(parents=True)
    runtime = output / 'runtime'
    recovered = output / 'recovered'
    env = {key: value for key, value in os.environ.items() if not key.startswith(('SPRING_', 'BAOBAB_'))}
    env['PYTHONPATH'] = str(ROOT / 'baobab-cli/src')
    cli = [sys.executable, '-c', 'from baobab_cli.main import run; run()']
    checks = []
    complete = False
    owned = None
    databases = set()
    source_database = None
    scratch_url = None
    recovery_url = None
    stack = ExitStack()
    def transport(database, name, arguments, timeout=180):
        if database.environment['PGHOST'] != '127.0.0.1' or int(database.environment['PGPORT']) != owned.details['host_port'] or database.database not in databases:
            raise ValueError('Non-owned PostgreSQL client transport refused.')
        arguments = list(arguments)
        internal = '/tmp/baobab-' + str(uuid4()) + '.dump'
        copied = None
        if name == 'pg_dump':
            index = arguments.index('--file') + 1
            copied = Path(arguments[index]); arguments[index] = internal
        if name == 'pg_restore':
            owned.command(['cp', arguments[-1], owned.container_id + ':' + internal], timeout=timeout)
            arguments[-1] = internal
        environment = dict(os.environ, PGPASSWORD=owned.password)
        call = ['docker', 'exec', '--env', 'PGPASSWORD', '--env', 'PGHOST=127.0.0.1', '--env', 'PGPORT=5432',
                '--env', 'PGUSER=baobab_test', '--env', 'PGDATABASE=' + database.database, owned.container_id, name, *arguments]
        result = subprocess.run(call, env=environment, capture_output=True, text=True, timeout=timeout)
        if result.returncode: raise ValueError('Owned PostgreSQL client operation failed: ' + name)
        if copied: owned.command(['cp', owned.container_id + ':' + internal, str(copied)], timeout=timeout)
        return result.stdout.strip()
    def command(*arguments):
        if args.database == 'postgres':
            # Only test client transport is adapted; real CLI, Java, SQL, dump and restore execute.
            from typer.testing import CliRunner
            from baobab_cli.cli import app
            with patch.dict(os.environ, env, clear=True):
                result = CliRunner().invoke(app, list(map(str, arguments)), input=owned.password + '\n')
            text, code = result.output, result.exit_code
        else:
            result = subprocess.run([*cli, *map(str, arguments)], cwd=ROOT, env=env, text=True,
                                    stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=900)
            text, code = result.stdout, result.returncode
        print(text, flush=True)
        if code: raise ValueError(f'CLI failed ({code}): {arguments[0:2]}')
        return text
    def check(name, condition):
        if not condition: raise ValueError('Verification failed: ' + name)
        checks.append(name); print('PASS: ' + name, flush=True)
    def port():
        with socket.socket() as listener:
            listener.bind(('127.0.0.1', 0)); return listener.getsockname()[1]
    selected_port = port()
    host = f'http://127.0.0.1:{selected_port}/baobab'
    def request(path, payload=None, token=None):
        headers = {'X-Baobab-Tenant': 'default'}
        if token: headers['Authorization'] = 'Bearer ' + token
        if payload is not None: headers['Content-Type'] = 'application/json'
        req = Request(host + path, json.dumps(payload).encode() if payload is not None else None, headers)
        with urlopen(req, timeout=30) as response:
            data = response.read()
            return json.loads(data) if 'json' in response.headers.get('Content-Type', '') else data
    def login():
        session = request('/api/auth/login', {'username': 'admin@baobab.local', 'password': PASSWORD})
        return session.get('accessToken') or session.get('access_token') or session['token']
    try:
        if args.database == 'postgres':
            from baobab_cli.services.postgres_testing import OwnedPostgres
            from baobab_cli.services.upgrade_postgres import Postgres
            owned = OwnedPostgres(str(uuid4()), output)
            owned.IMAGE = 'postgres:' + args.postgres_major + '-alpine'
            settings = owned.start()
            databases.add(owned.database)
            source_database = Postgres(settings['baobab.datasource.url'], 'baobab_test', owned.password)
            for prefix in ('baobab_rehearsal_', 'baobab_recovery_'):
                name = prefix + owned.run_id.replace('-', '')
                transport(source_database, 'psql', ['-X', '-w', '-v', 'ON_ERROR_STOP=1', '-c', 'CREATE DATABASE "' + name + '"'])
                databases.add(name)
                url = source_database.url.rsplit('/', 1)[0] + '/' + name
                if prefix.startswith('baobab_rehearsal'): scratch_url = url
                else: recovery_url = url
            stack.enter_context(patch.object(Postgres, 'command', transport))
        command('release', 'setup', args.server.resolve(), '--target', runtime)
        config = runtime / '.baobab'
        (config / 'data').mkdir()
        (config / 'config').mkdir()
        (config / 'config/local-bootstrap.json').write_text(json.dumps({'admin': HASH, 'test': HASH}))
        (config / 'production.properties').write_text('\n'.join([
            'spring.profiles.active=production',
            f'spring.datasource.url=jdbc:h2:file:{(config / "data/baobab").as_posix()};MODE=PostgreSQL;DB_CLOSE_ON_EXIT=FALSE',
            'spring.datasource.username=sa', 'spring.datasource.password=', 'spring.datasource.driver-class-name=org.h2.Driver',
            'baobab.security.authentication.local.enabled=true',
            'baobab.security.authentication.local.bootstrap-file=' + (config / 'config/local-bootstrap.json').as_posix(),
            'baobab.security.sessions.storage=jdbc', 'baobab.security.login-rate-limit.storage=jdbc',
            'baobab.runtime.mode=live', 'baobab.runtime.allow-core-document-authoring=false',
            'baobab.security.development-actor-auth-enabled=false', 'baobab.security.seed-demo-users=false',
        ]) + '\n')
        if owned:
            original = (config / 'production.properties').read_text()
            original = original.replace('spring.datasource.url=jdbc:h2:file:' + (config / 'data/baobab').as_posix() + ';MODE=PostgreSQL;DB_CLOSE_ON_EXIT=FALSE',
                                        'spring.datasource.url=' + source_database.url)
            original = original.replace('spring.datasource.username=sa', 'spring.datasource.username=baobab_test')
            original = original.replace('spring.datasource.password=\n', 'spring.datasource.password=${BAOBAB_DB_PASSWORD}\n')
            original = original.replace('org.h2.Driver', 'org.postgresql.Driver')
            (config / 'production.properties').write_text(original)
            (config / 'config/secrets.json').write_text(json.dumps({'BAOBAB_DB_PASSWORD': owned.password}))
        # Baobab owns its DataSource; Spring's namespace is also kept consistent
        # for tools and conventional Spring integrations.
        configured = (config / 'production.properties').read_text()
        configured += '\n'.join(line.replace('spring.datasource.', 'baobab.datasource.', 1)
                                for line in configured.splitlines() if line.startswith('spring.datasource.')) + '\n'
        (config / 'production.properties').write_text(configured)
        command('runtime', 'configure', '--target', runtime, '--port', selected_port, '--context-path', '/baobab')
        command('start', '--target', runtime)
        token = login()
        check('core boots and authenticates without custom apps', bool(token))
        check('core installed app list is empty', not json.loads((config / 'installed-apps.json').read_text())['apps'])
        check('Desk is served before any custom app exists', bool(request('/desk-ui/login')))
        users = request('/api/document/User', token=token)
        check('two initial users exist before Task installation', len(users) == 2)
        try:
            request('/task-portal/', token=token)
            raise ValueError('Task portal was incorrectly bundled')
        except HTTPError as error:
            check('Task portal unavailable and no app artifacts on core-only runtime',
                  error.code in (401, 404) and not list((runtime / 'baobab-apps').glob('*/app.jar')))
        install_options = ['--writers-paused', '--side-effects-isolated', '--rehearsal-db-url', scratch_url,
                           '--rehearsal-db-user', 'baobab_test'] if owned else []
        command('app', 'install', args.app.resolve(), '--target', runtime, *install_options)
        token = login()
        check('Task is separately registered after core already ran', len(json.loads((config / 'installed-apps.json').read_text())['apps']) == 1)
        check('Task portal is served after separate installation', bool(request('/task-portal/')))
        project = request('/api/document/Project', {'project_name': 'Independent app proof', 'status': 'Planning',
                        'start_date': '2026-10-15', 'end_date': '2026-11-15'}, token)
        check('Task app lifecycle REST write works', bool(project.get('name')))
        command('stop', '--target', runtime)
        command('app', 'backup', 'task', '--target', runtime)
        snapshots = sorted((config / 'backups').glob('snapshot-*'), key=lambda p: p.stat().st_mtime)
        snapshot = snapshots[-1]
        command('app', 'uninstall', 'task', '--target', runtime)
        check('uninstall retains compiled app artifacts', (runtime / 'baobab-apps/baobab-task/app.jar').is_file())
        check('uninstall deactivates app state', not json.loads((config / 'installed-apps.json').read_text())['apps'][0]['installed'])
        command('start', '--target', runtime)
        check('core still boots after app deactivation', bool(login()))
        command('stop', '--target', runtime)
        command('app', 'delete', 'task', '--force', '--target', runtime)
        check('removal archives app rather than dropping its data', not (runtime / 'baobab-apps/baobab-task').exists())
        recovery_options = ['--recovery-db-url', recovery_url, '--recovery-db-user', 'baobab_test'] if owned else []
        command('app', 'restore', snapshot, '--target', recovered, *recovery_options)
        check('recovery retains the supported sequential update epoch',
              json.loads((recovered / '.baobab/state/upgrade-epoch.json').read_text())['epoch'] ==
              json.loads((snapshot / 'snapshot.json').read_text())['identity']['epoch'])
        command('runtime', 'configure', '--target', recovered, '--port', selected_port, '--context-path', '/baobab')
        command('start', '--target', recovered)
        token = login()
        projects = request('/api/document/Project', token=token)
        check('matched recovery restores installed app and business record', any(p.get('name') == project['name'] for p in projects))
        check('matched recovery restores custom portal', bool(request('/task-portal/')))
        complete = True
    finally:
        for target in (runtime, recovered):
            if (target / '.baobab/production-runtime.json').exists():
                try: command('stop', '--target', target)
                except Exception as error:
                    complete = False
                    print('Owned-runtime cleanup needs inspection: ' + str(error), flush=True)
        stack.close()
        if owned: owned.stop()
        (output / 'verification.json').write_text(json.dumps({'outcome': 'passed' if complete else 'failed',
                                                           'server_sha256': hashlib.sha256(args.server.read_bytes()).hexdigest(),
                                                           'app_sha256': hashlib.sha256(args.app.read_bytes()).hexdigest(),
                                                           'checks': checks, 'passed': len(checks), 'database': 'isolated-' + args.database,
                                                           'postgres_major': args.postgres_major if owned else None,
                                                           'source_user_runtime_touched': False}, indent=2))


if __name__ == '__main__': main()
