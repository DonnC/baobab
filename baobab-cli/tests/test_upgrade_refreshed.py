import re
import unittest
from pathlib import Path

from baobab_cli.services import upgrade_refreshed as refreshed
from baobab_cli.services.upgrade_postgres import quote
from baobab_cli.services.upgrade_safety import assert_preserved

SERVER = Path(__file__).resolve().parents[2] / 'baobab-server/src/main/java/com/baobab/server/config'


class UpgradeRefreshedTest(unittest.TestCase):
    def test_a_site_table_is_compared_in_full(self):
        self.assertEqual(['"id"', '"version"'], refreshed.compared_values('public', 'tabProject', ['id', 'version'], quote))
        self.assertEqual(['"app_version"'], refreshed.compared_values('other', 'tabInstalledApp', ['app_version'], quote))

    def test_an_installed_app_may_change_version_but_not_be_switched_off(self):
        values = refreshed.compared_values('public', 'tabInstalledApp', ['app_id', 'app_version', 'enabled', 'version'], quote)
        self.assertEqual(['"app_id"', '"enabled"'], values)

    def test_a_migration_record_must_stay(self):
        values = refreshed.compared_values('public', 'databasechangelog', ['author', 'dateexecuted', 'filename', 'id', 'md5sum'], quote)
        self.assertEqual(['"author"', '"filename"', '"id"'], values)

    def test_page_fingerprint_reads_the_fields_the_server_does(self):
        source = (SERVER / 'WebPageBootstrapper.java').read_text(encoding='utf-8')
        fields = re.search(r'SHIPPED_FIELDS = List\.of\((.*?)\);', source)[1]
        self.assertEqual(list(refreshed.PAGE_FIELDS), re.findall(r'"(\w+)"', fields))

    def test_a_permission_may_be_added_and_not_taken_away(self):
        def state(actions):
            return {'tables': {'public.tabRolePermission': {'columns': {}, 'constraints': [], 'rows': {'r': 1},
                                                           'growing': {'r': actions}}}}
        assert_preserved(state('approve'), state('["approve","close"]'))
        with self.assertRaisesRegex(ValueError, 'permission was taken away'):
            assert_preserved(state('approve,close'), state('approve'))


if __name__ == '__main__':
    unittest.main()
