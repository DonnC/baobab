import json
import tempfile
import unittest
from pathlib import Path

from baobab_cli.services.benchmark_reports import write_benchmark_report, write_comparison_report, read_summary


class BenchmarkReportsTest(unittest.TestCase):
    def test_write_throughput_uses_native_statistics_window_and_missing_writes_stay_unknown(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            for writes in [None, 20]:
                (root / "summary.json").write_text(json.dumps({"requests": 100, "requests_per_second": 10,
                    "successful_api_writes": writes}))
                self.assertEqual(read_summary(root).get("successful_api_writes_per_second"), None if writes is None else 2)

    def test_report_includes_measured_operations_and_does_not_invent_database_writes(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            manifest = {"status": "passed", "users": 500, "scenario": "mixed", "benchmark_label": "baseline"}
            (root / "summary.json").write_text(json.dumps({"requests": 100, "failures": 0,
                "peak_users": 25, "successful_api_writes": 30, "p95_ms": 90,
                "operations": [{"method": "POST", "name": "create Project", "requests": 10,
                    "failures": 0, "p95_ms": 110, "requests_per_second": 2}]}))
            report = write_benchmark_report(root, manifest).read_text()
            self.assertIn("500", report)
            self.assertIn("25", report)
            self.assertIn("create Project", report)
            self.assertIn("30", report)
            self.assertIn("not measured", report)
            self.assertIn("Not measured by this workload; use test benchmark", report)
            self.assertIn("target concurrency was not reached", report)

    def test_failed_startup_still_gets_a_report_without_fabricated_metrics(self):
        with tempfile.TemporaryDirectory() as directory:
            report = write_benchmark_report(Path(directory), {"status": "failed", "error": "startup failed"}).read_text()
            self.assertIn("startup failed", report)
            self.assertIn("not measured", report)

    def test_missing_historical_peak_does_not_claim_target_was_not_reached(self):
        with tempfile.TemporaryDirectory() as directory:
            report = write_benchmark_report(Path(directory), {"users": 500}).read_text()
            self.assertIn("Target concurrency is unverified", report)
            self.assertNotIn("target concurrency was not reached", report)

    def test_comparison_preserves_failed_runs_and_build_identity(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            for name, status, digest in [("first", "passed", "abc"), ("second", "failed", "def")]:
                run = root / name
                run.mkdir()
                (run / "run.json").write_text(json.dumps({"status": status, "jar_sha256": digest,
                    "scenario": "mixed", "users": 500, "benchmark_label": name}))
            report = write_comparison_report(root, root / "comparison.md").read_text()
            for text in ["passed", "failed", "abc", "def", "No automatic speedup"]:
                self.assertIn(text, report)
