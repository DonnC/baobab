import json
import tempfile
import unittest
from pathlib import Path
from baobab_cli.services.call_testing import write_evidence, memory_budget
from baobab_cli.services.call_benchmarks import write_matrix_report


class CallEvidenceTest(unittest.TestCase):
    def test_memory_budget_protects_startup_and_two_postgres_replicas(self):
        mib = 1024 * 1024
        self.assertFalse(memory_budget(10000, 1000 * mib, before_start=True)["allowed"])
        self.assertTrue(memory_budget(5, 1000 * mib, before_start=True)["allowed"])
        self.assertFalse(memory_budget(5, 1000 * mib, before_start=True, database="postgres")["allowed"])
        self.assertTrue(memory_budget(5, 1000 * mib, before_start=False)["allowed"])
    def test_evidence_uses_row_deltas_and_one_global_sql_snapshot(self):
        before = {tenant: {"rows": 10, "malformedRows": 0, "updatedRows": 0, "auditVersions": 0,
                           "sql": {"executionAttempts": 20, "batchExecutions": 0, "jdbcAffectedRows": 10}}
                  for tenant in ("default", "tenant-alpha")}
        after = {tenant: {"rows": 12, "malformedRows": 0, "updatedRows": 2, "auditVersions": 2,
                          "sql": {"executionAttempts": 30, "batchExecutions": 1, "jdbcAffectedRows": 14}}
                 for tenant in before}
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            write_evidence(root, before, after)
            result = json.loads((root / "call-evidence.json").read_text())
            self.assertEqual(result["persisted_rows"], 4)
            self.assertEqual(result["updated_rows"], 4)
            self.assertEqual(result["audit_versions"], 4)
            self.assertEqual(result["sql_delta"]["executionAttempts"], 10)

    def test_matrix_preserves_failed_missing_results_without_fake_zeroes(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            write_matrix_report(root, [{"path": "service", "users": 500, "status": "failed", "error": "startup"}])
            report = (root / "comparison.md").read_text()
            self.assertIn("failed", report)
            self.assertIn("not measured", report)
            self.assertIn("DocumentService", report)
