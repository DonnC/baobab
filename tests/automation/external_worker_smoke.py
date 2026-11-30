"""Invoked by the Java cross-language test against its isolated HTTP gateway."""
import os
import tempfile
from baobab_rpa import Client, Worker, completed

with tempfile.TemporaryDirectory() as spool:
    worker = Worker(Client(os.environ["AUTOMATION_TEST_URL"], os.environ.get("AUTOMATION_TEST_TENANT", "tenant-a"), os.environ.get("AUTOMATION_TEST_TOKEN", "synthetic-token")), spool)
    def verify(context):
        assert context.input["customer"] == "synthetic"
        context.check_control()
        if "AUTOMATION_TEST_TOKEN" in os.environ:
            context.save_checkpoint({"native": context.checkpoint["native"], "external": "verified"})
        if os.environ.get("BAOBAB_AUTOMATION_BROWSER_SMOKE") == "1":
            # Real browser execution inside the SDK handler, against a controlled target.
            from browser_scenarios import BrowserScenarios
            BrowserScenarios.setUpClass()
            test = BrowserScenarios("test_local_eod_credentials_and_uncertain_commit")
            import unittest
            result = unittest.TestResult()
            try:
                test.run(result)
                assert result.wasSuccessful(), (result.errors, result.failures)
            finally:
                BrowserScenarios.tearDownClass()
        return completed("VERIFIED", {"verified": True})
    receipt = worker.poll("external.verify@1", verify) if "AUTOMATION_TEST_TOKEN" in os.environ else worker.execute(os.environ["AUTOMATION_TEST_RUN"], "external.verify@1", verify)
    assert receipt["state"] == "COMPLETED", receipt
    print("External Python worker completed the Java-started workflow")
