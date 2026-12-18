import re
import unittest
from pathlib import Path

from baobab_cli.services.upgrade_postgres import VOLATILE_TABLES

ROOT = Path(__file__).resolve().parents[2]


class VolatileTablesTest(unittest.TestCase):
    def test_both_data_checks_leave_out_the_same_framework_tables(self):
        probe = (ROOT / 'baobab-core/src/main/java/com/baobab/core/tools/RuntimeDatabaseProbe.java').read_text(encoding='utf-8')
        declared = re.search(r'VOLATILE = Set\.of\((.*?)\);', probe, re.S)[1]
        self.assertEqual(VOLATILE_TABLES, set(re.findall(r'"([a-z0-9_]+)"', declared)))

    def test_counters_that_a_new_app_moves_are_left_out(self):
        self.assertLessEqual({'baobab_permission_generation', 'baobab_applied_changelog'}, VOLATILE_TABLES)
