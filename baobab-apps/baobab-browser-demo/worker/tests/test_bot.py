import unittest
from unittest.mock import Mock
from bot import review, recovery, finish


class BotTest(unittest.TestCase):
    def context(self):
        ctx = Mock()
        ctx.input, ctx.checkpoint, ctx.outputs = {}, {}, {}
        return ctx

    def test_review_is_bounded_and_resumes_from_durable_checkpoint(self):
        ctx = self.context()
        first = review(ctx)
        self.assertEqual("waiting", first["status"])
        ctx.save_checkpoint.assert_called_once()
        ctx.checkpoint = ctx.save_checkpoint.call_args.args[0]
        self.assertEqual("REVIEWED", review(ctx)["code"])
        ctx.input, ctx.checkpoint = {"reviewSeconds": 9999}, {}
        self.assertEqual("none", review(ctx)["effect"])

    def test_uncertainty_is_explicit_not_a_blind_retry(self):
        ctx = self.context()
        self.assertEqual("unknown", recovery(ctx)["effect"])
        self.assertFalse(ctx.save_checkpoint.call_args.args[0]["externalWrites"])
        ctx.input = {"simulateUncertain": False}
        self.assertEqual("VERIFIED", recovery(ctx)["code"])

    def test_finish_uses_prior_verified_outputs(self):
        ctx = self.context()
        ctx.outputs = {"inspect": {"sharedSession": True}, "recovery": {"operatorVerified": True}}
        self.assertTrue(finish(ctx)["output"]["sharedSession"])
        self.assertTrue(finish(ctx)["output"]["verified"]["operatorVerified"])
