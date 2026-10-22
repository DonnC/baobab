import unittest
import json
import tempfile
from pathlib import Path
from baobab_cli.services.call_benchmarks import validate_matrix, PATHS


class CallBenchmarksTest(unittest.TestCase):
    def test_historical_pass_is_not_presented_as_complete_after_forced_stop(self):
        from baobab_cli.services.call_benchmarks import write_matrix_report
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            run = root / "run"
            run.mkdir()
            (run / "summary.json").write_text(json.dumps({"requests": 5, "peak_users": 10000}))
            (run / "locust.log").write_text("Not all users finished their tasks")
            rows = [{"path": "sql-batch", "users": 10000, "status": "passed", "run": str(run)}]
            write_matrix_report(root, rows)
            self.assertIn("incomplete: forced stop", (root / "comparison.md").read_text())
            self.assertEqual(json.loads((root / "matrix.json").read_text())[0]["status"], "passed")

    def test_validates_every_path_and_level_before_launch(self):
        self.assertEqual(validate_matrix("service,sql-single", "500,1000", 30, 500, 10),
                         (["service", "sql-single"], [500, 1000]))
        for paths, levels, duration, spawn, batch in [
            ("arbitrary-sql", "500", 30, 500, 10), ("service", "0", 30, 500, 10),
            ("service", "10001", 30, 500, 10), ("service", "10000", 10, 1, 10),
            ("service", "500", 30, 500, 101), ("service,service", "500", 30, 500, 10),
            ("service", "500", 30, float("nan"), 10),
        ]:
            with self.assertRaises(ValueError):
                validate_matrix(paths, levels, duration, spawn, batch)

    def test_guarantees_and_unit_are_declared_for_all_paths(self):
        for path, contract in PATHS.items():
            self.assertIn(contract["unit"], ("rows", "messages", "reads"))
            self.assertTrue(contract["preserves"])
            self.assertTrue(contract["bypasses"])
        self.assertEqual(PATHS["sql-single"]["preserves"], PATHS["sql-batch"]["preserves"])


if __name__ == "__main__":
    unittest.main()
