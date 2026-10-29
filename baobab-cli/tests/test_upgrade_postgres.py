import json
import unittest
from pathlib import Path
from unittest.mock import patch, Mock
from baobab_cli.services.upgrade_postgres import Postgres


class UpgradePostgresTest(unittest.TestCase):
    def test_naming_capture_preserves_scopes_and_reports_values_separately(self):
        statements = []
        def query(sql):
            statements.append(sql)
            if 'information_schema.columns' in sql:
                return [{'schema': 'public', 'table': 'tabNamingSequence', 'column': name, 'descriptor': {'type': 'text'}}
                        for name in ('tenant_id', 'resource_name', 'resolved_prefix', 'digits', 'next_value', 'modified_at')]
            if 'c.relkind' in sql: return ['public.tabNamingSequence']
            if 'pg_constraint' in sql or 'pg_sequences' in sql: return []
            if ', next_value)' in sql: return {'scope': 7}
            return {'scope': 1}
        with patch.object(self.database().__class__, 'query', side_effect=query):
            result = self.database().capture()['tables']['public.tabNamingSequence']
        self.assertEqual({'scope': 7}, result['counters'])
        self.assertEqual({'scope': 1}, result['rows'])
        projection = next(sql for sql in statements if 'GROUP BY 1' in sql)
        self.assertNotIn('"next_value"', projection)
        self.assertNotIn('"modified_at"', projection)
        self.assertIn('"tenant_id"', projection)

    def database(self):
        return Postgres('jdbc:postgresql://localhost:5432/dedicated', 'baobab', 'private-password')

    def test_credentials_are_environment_only_and_query_is_read_only(self):
        with patch('shutil.which', return_value='/usr/bin/psql'), patch('subprocess.run') as run:
            run.return_value = Mock(returncode=0, stdout='0')
            self.database().assert_no_other_clients()
        args, kwargs = run.call_args
        self.assertNotIn('private-password', ' '.join(args[0]))
        self.assertEqual(kwargs['env']['PGPASSWORD'], 'private-password')
        commands = [args[0][i + 1] for i, value in enumerate(args[0]) if value == '-c']
        self.assertIn('REPEATABLE READ READ ONLY', commands[0])
        self.assertEqual("SET LOCAL TIME ZONE 'UTC'", commands[1])
        self.assertEqual('COMMIT', commands[-1])

    def test_postgres14_last_result_behavior_preserves_select_with_separate_commands(self):
        def psql(arguments, **kwargs):
            # psql 14 prints only the final result for each individual -c string.
            results = []
            for index, argument in enumerate(arguments):
                if argument == '-c':
                    final = arguments[index + 1].strip().rstrip(';').split(';')[-1].strip()
                    if final == 'SELECT 1': results.append('1')
            return Mock(returncode=0, stdout='\n'.join(results), stderr='')
        with patch('shutil.which', return_value='/usr/bin/psql'), patch('subprocess.run', side_effect=psql) as run:
            self.assertEqual(1, self.database().query('SELECT 1'))
            self.assertEqual(1, run.call_count)  # Same connection and transaction.

    def test_empty_or_malformed_probe_result_is_actionable_and_redacted(self):
        for output in ('', 'private-record-value', '0\n1'):
            with self.subTest(output=output), patch.object(Postgres, 'command', return_value=output):
                with self.assertRaisesRegex(ValueError, 'psql.*integrity result') as raised:
                    self.database().query('SELECT 1')
                self.assertNotIn('private-record-value', str(raised.exception))

    def test_client_diagnostics_do_not_leak_record_values(self):
        with patch('shutil.which', return_value='/usr/bin/psql'), patch('subprocess.run', return_value=Mock(returncode=1, stderr='private-record-value')):
            with self.assertRaisesRegex(ValueError, 'diagnostics redacted') as raised:
                self.database().command('psql', [])
        self.assertNotIn('private-record-value', str(raised.exception))

    def test_unsupported_urls_and_embedded_credentials_are_rejected(self):
        for url in ('jdbc:h2:file:production', 'jdbc:postgresql://user:password@host/db',
                    'jdbc:postgresql://host/db%20name', 'jdbc:postgresql://host/db#other',
                    'jdbc:postgresql://host/', 'jdbc:postgresql://first,second/db',
                    'jdbc:postgresql://host/a\tb', 'jdbc:postgresql://host:0/db',
                    'jdbc:postgresql://host/db?options=-c%20search_path%3Dpublic'):
            with self.subTest(url=url), self.assertRaises(ValueError): Postgres(url, 'user', 'password')

    def test_restore_refuses_nonempty_database_before_pg_restore(self):
        db = self.database()
        with patch.object(db, 'query', return_value=1), patch.object(db, 'command') as command:
            with self.assertRaisesRegex(ValueError, 'not empty'): db.restore_empty(Path('backup.dump'))
        command.assert_not_called()

    def test_row_hash_projection_is_canonical_after_saved_report_reorders_columns(self):
        statements = []
        def query(sql):
            statements.append(sql)
            if 'information_schema.columns' in sql:
                return [{'schema': 'public', 'table': 'fixture', 'column': name, 'descriptor': {'type': 'text'}} for name in ('z', 'a')]
            if 'c.relkind' in sql: return ['public.fixture']
            if 'pg_constraint' in sql or 'pg_sequences' in sql: return []
            return {'hash': 1}
        db = self.database()
        with patch.object(db, 'query', side_effect=query):
            baseline = db.capture()
            loaded = json.loads(json.dumps(baseline, sort_keys=True))
            db.capture(loaded)
        hashes = [sql for sql in statements if 'sha256' in sql]
        self.assertEqual(len(hashes), 2)
        self.assertEqual(hashes[0], hashes[1])
        self.assertIn('jsonb_build_array("a","z")', hashes[0])


class RehearsalDatabaseTest(unittest.TestCase):
    def test_sibling_create_and_drop_use_quoted_names_outside_transactions(self):
        from unittest.mock import patch
        from baobab_cli.services.upgrade_postgres import Postgres
        source = Postgres('jdbc:postgresql://db.internal:5432/business?sslmode=require', 'baobab', 'pw')
        with patch.object(Postgres, 'command', return_value='') as command:
            target = source.create_database('baobab_rehearsal_task_1a2b3c4d')
            source.drop_database('baobab_rehearsal_task_1a2b3c4d')
        self.assertEqual('jdbc:postgresql://db.internal:5432/baobab_rehearsal_task_1a2b3c4d?sslmode=require', target.url)
        self.assertEqual(('baobab', 'pw'), (target.username, target.password))
        sql = [call.args[1][-1] for call in command.call_args_list]
        self.assertEqual(['CREATE DATABASE "baobab_rehearsal_task_1a2b3c4d" TEMPLATE template0',
                          'DROP DATABASE IF EXISTS "baobab_rehearsal_task_1a2b3c4d" WITH (FORCE)'], sql)
        with self.assertRaises(ValueError): source.drop_database('business')
        with self.assertRaises(ValueError): source.sibling('bad"; DROP')

