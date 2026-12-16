"""Read-only integrity probes and explicit dump/restore to an EMPTY scratch DB.

No DROP, --clean, or restore into the source database. Passwords stay off argv.
"""
from __future__ import annotations
import json
import os
import re
from pathlib import Path
import shutil
import subprocess
from urllib.parse import urlparse, parse_qs
from baobab_cli.services import upgrade_refreshed

# The framework's own bookkeeping, which a start changes: never a site's records. RuntimeDatabaseProbe has the same list.
VOLATILE_TABLES = {'spring_session', 'spring_session_attributes', 'oauth2_authorization', 'baobab_signing_keys',
                   'baobab_auth_rate_limits', 'baobab_auth_lock', 'databasechangeloglock',
                   'baobab_permission_generation', 'baobab_applied_changelog'}


def quote(name: str) -> str:
    return '"' + name.replace('"', '""') + '"'


class Postgres:
    def __init__(self, url: str, username: str, password: str):
        if not url.startswith('jdbc:postgresql://'):
            raise ValueError('Guarded upgrades currently require PostgreSQL; H2 upgrades are refused.')
        if any(character.isspace() or ord(character) < 32 or ord(character) == 127 for character in url):
            raise ValueError('JDBC URL must be canonical, without whitespace/control characters.')
        parsed = urlparse(url.removeprefix('jdbc:'))
        if parsed.netloc.endswith(':') or (parsed.port is not None and not 1 <= parsed.port <= 65535):
            raise ValueError('Invalid explicit PostgreSQL port.')
        options = parse_qs(parsed.query, keep_blank_values=True)
        if (parsed.username or parsed.password or parsed.fragment or not parsed.hostname
                or '%' in parsed.netloc or ',' in parsed.netloc
                or not re.fullmatch('/[A-Za-z0-9_][A-Za-z0-9_.-]*', parsed.path)
                or set(options) - {'sslmode'} or any(len(values) != 1 for values in options.values())):
            raise ValueError('Unsupported JDBC connection options; use canonical URL and separate credentials.')
        if options.get('sslmode', ['prefer'])[0] not in ('disable', 'allow', 'prefer', 'require', 'verify-ca', 'verify-full'):
            raise ValueError('Unsupported PostgreSQL sslmode.')
        self.url = url
        self.username = username
        self.password = password
        self.database = parsed.path.lstrip('/')
        self.environment = dict(os.environ, PGHOST=parsed.hostname or 'localhost', PGPORT=str(parsed.port or 5432),
                                PGDATABASE=self.database, PGUSER=username, PGPASSWORD=password,
                                PGCONNECT_TIMEOUT='10', PGSSLMODE=options.get('sslmode', ['prefer'])[0])

    def command(self, name, args, timeout=180):
        executable = shutil.which(name)
        if not executable:
            raise ValueError(f'{name} required; install matching PostgreSQL client tools yourself.')
        try:
            result = subprocess.run([executable, *args], env=self.environment, capture_output=True,
                                    text=True, encoding="utf-8", errors="replace", timeout=timeout, check=False)
        except subprocess.TimeoutExpired:
            raise ValueError(f'{name} timed out; diagnostics redacted.') from None
        if result.returncode:
            # SQL/diagnostics can contain user data or credentials; do not print them.
            raise ValueError(f'{name} operation failed; inspect database access/privileges (diagnostics redacted).')
        return result.stdout.strip()

    def query(self, sql):
        # psql 14 prints only the last result of each -c request. Separate
        # requests keep SELECT output while sharing one read-only transaction.
        result = self.command('psql', ['-X', '-w', '-q', '-A', '-t', '-v', 'ON_ERROR_STOP=1', '-c',
            'BEGIN ISOLATION LEVEL REPEATABLE READ READ ONLY', '-c', "SET LOCAL TIME ZONE 'UTC'",
            '-c', sql, '-c', 'COMMIT'])
        if not result:
            raise ValueError('psql returned an empty integrity result. Check PostgreSQL client compatibility; database diagnostics redacted.')
        try:
            return json.loads(result)
        except json.JSONDecodeError:
            raise ValueError('psql returned an invalid integrity result. Check PostgreSQL client compatibility; database diagnostics redacted.') from None

    def sibling(self, database: str) -> 'Postgres':
        """The same server and credentials, connected to another database."""
        if not re.fullmatch('[A-Za-z0-9_]+', database):
            raise ValueError('Invalid database name.')
        base, _, query = self.url.partition('?')
        return Postgres(base.rsplit('/', 1)[0] + '/' + database + ('?' + query if query else ''), self.username, self.password)

    def can_create_databases(self) -> bool:
        return self.query("SELECT CASE WHEN rolcreatedb OR rolsuper THEN 1 ELSE 0 END FROM pg_roles WHERE rolname=current_user") == 1

    def create_database(self, database: str) -> 'Postgres':
        target = self.sibling(database)
        # CREATE DATABASE cannot run inside a transaction, so it is a single psql request.
        self.command('psql', ['-X', '-w', '-q', '-v', 'ON_ERROR_STOP=1', '-c',
                              f'CREATE DATABASE {quote(database)} TEMPLATE template0'])
        return target

    def drop_database(self, database: str) -> None:
        if database == self.database:
            raise ValueError('Refusing to drop the connected database.')
        self.command('psql', ['-X', '-w', '-q', '-v', 'ON_ERROR_STOP=1', '-c',
                              f'DROP DATABASE IF EXISTS {quote(database)} WITH (FORCE)'])

    def assert_no_other_clients(self):
        count = self.query("SELECT count(*) FROM pg_stat_activity WHERE datname=current_database() AND pid<>pg_backend_pid()")
        if count:
            raise ValueError('Database has other connected clients. Pause/disconnect all writers before upgrading.')

    def assert_empty(self):
        count = self.query("SELECT count(*) FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace "
                           "WHERE n.nspname NOT IN ('pg_catalog','information_schema') AND n.nspname NOT LIKE 'pg_%' AND c.relkind IN ('r','p','v','m','S')")
        if count:
            raise ValueError('Scratch database is not empty. Refusing restore; obtain a fresh DBA-provisioned database.')

    def dump(self, output: Path):
        if output.exists(): raise ValueError('Dump output already exists.')
        self.command('pg_dump', ['-w', '--format=custom', '--file', str(output)], timeout=3600)
        output.chmod(0o600)
        if not output.is_file() or not output.stat().st_size:
            raise ValueError('Database dump is empty.')

    def restore_empty(self, dump: Path):
        self.assert_empty()
        self.assert_no_other_clients()
        self.command('pg_restore', ['-w', '--exit-on-error', '--no-owner', '--no-privileges',
                                   '--dbname', self.database, str(dump)], timeout=3600)

    def capture(self, baseline=None):
        schema = self.query("""SELECT coalesce(jsonb_agg(jsonb_build_object(
            'schema',table_schema,'table',table_name,'column',column_name,
            'descriptor',jsonb_build_object('type',data_type,'udt',udt_name,'udt_schema',udt_schema,
                'length',character_maximum_length,'precision',numeric_precision,'scale',numeric_scale,
                'nullable',is_nullable,'default',column_default)) ORDER BY table_schema,table_name,ordinal_position),'[]')
            FROM information_schema.columns WHERE table_schema NOT IN ('pg_catalog','information_schema')
            AND table_schema NOT LIKE 'pg_%' AND (table_schema,table_name) IN
            (SELECT n.nspname,c.relname FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace WHERE c.relkind IN ('r','p'))""")
        tables = {}
        for item in schema:
            if item['table'].lower() in VOLATILE_TABLES: continue
            key = item['schema'] + '.' + item['table']
            table = tables.setdefault(key, {'schema': item['schema'], 'name': item['table'], 'columns': {}})
            table['columns'][item['column']] = item['descriptor']
        catalog = self.query("SELECT coalesce(jsonb_agg(n.nspname || '.' || c.relname),'[]') FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace WHERE c.relkind IN ('r','p') AND n.nspname NOT IN ('pg_catalog','information_schema') AND n.nspname NOT LIKE 'pg_%'")
        expected = {name for name in catalog if name.rsplit('.', 1)[-1].lower() not in VOLATILE_TABLES}
        if set(tables) != expected:
            raise ValueError('Database role cannot inspect every permanent user table; backup/integrity scope would be incomplete.')
        constraints = self.query("""SELECT coalesce(jsonb_agg(jsonb_build_object('schema',n.nspname,'table',c.relname,
            'definition',pg_get_constraintdef(k.oid),'validated',k.convalidated)),'[]') FROM pg_constraint k
            JOIN pg_class c ON c.oid=k.conrelid JOIN pg_namespace n ON n.oid=c.relnamespace
            WHERE n.nspname NOT IN ('pg_catalog','information_schema') AND n.nspname NOT LIKE 'pg_%'""")
        for key, table in tables.items():
            table['constraints'] = sorted(str(x['validated']) + ':' + x['definition'] for x in constraints
                                         if x['schema'] == table['schema'] and x['table'] == table['name'])
            # Canonical order survives JSON report serialization and pg_restore column order.
            columns = sorted(baseline['tables'][key]['columns']) if baseline and key in baseline['tables'] else sorted(table['columns'])
            if set(columns) - set(table['columns']):
                table['rows'] = {}; continue  # Integrity comparator reports missing columns first.
            qualified = quote(table['schema']) + '.' + quote(table['name'])
            naming = table['schema'] == 'public' and table['name'].lower() == 'tabnamingsequence'
            if naming:
                if 'next_value' not in columns: raise ValueError('Naming counter column missing.')
                columns = [column for column in columns if column not in ('next_value', 'modified_at')]
            values = ','.join(upgrade_refreshed.compared_values(table['schema'], table['name'], columns, quote))
            # Multiset hashes preserve duplicate rows; only old columns are projected after additive changes.
            table['rows'] = self.query(f"SELECT coalesce(jsonb_object_agg(h,n),'{{}}') FROM "
                f"(SELECT encode(sha256(convert_to(jsonb_build_array({values})::text,'UTF8')),'hex') h,count(*) n "
                f"FROM {qualified} GROUP BY 1) hashes")
            growing = upgrade_refreshed.grows(table['schema'], table['name'])
            if growing:
                table['growing'] = self.query(f"SELECT coalesce(jsonb_object_agg("
                    f"encode(sha256(convert_to(jsonb_build_array({values})::text,'UTF8')),'hex'), "
                    f"coalesce({upgrade_refreshed.DATA}->>'{growing}', '')),'{{}}') FROM {qualified}")
            if naming:
                table['counters'] = self.query(f"SELECT coalesce(jsonb_object_agg("
                    f"encode(sha256(convert_to(jsonb_build_array({values})::text,'UTF8')),'hex'), next_value),'{{}}') FROM {qualified}")
        sequences = self.query("SELECT coalesce(jsonb_agg(jsonb_build_object('schema',schemaname,'name',sequencename,'last',last_value)),'[]') FROM pg_sequences WHERE schemaname NOT LIKE 'pg_%'")
        return {'tables': tables, 'sequences': sorted(sequences, key=lambda s: (s['schema'], s['name']))}
