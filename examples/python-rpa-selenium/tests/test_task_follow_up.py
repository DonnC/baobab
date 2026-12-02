import sys
import unittest
from pathlib import Path
from types import SimpleNamespace
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "src"))
from baobab_rpa import ValidationError  # noqa: E402
from bot import task_follow_up  # noqa: E402


def context(comments=(), reference=("Task", "task-id")):
    client = mock.Mock()
    client.get_document.return_value = {"id": "task-id", "name": "TSK-1", "subject": "Renew the licence"}
    client.list_documents.return_value = list(comments)
    client.save_document.return_value = {"name": "comment-1"}
    metadata = {"actor": "bot@example.org"}
    if reference:
        metadata.update(referenceType=reference[0], referenceId=reference[1])
    return SimpleNamespace(client=client, run_id="run-7", metadata=metadata, check_control=lambda: None)


class TaskFollowUpTest(unittest.TestCase):
    def test_comments_on_the_task_once(self):
        ctx = context()
        result = task_follow_up.follow_up(ctx)
        self.assertEqual(result["code"], "FOLLOWED_UP")
        saved = ctx.client.save_document.call_args.args[1]
        self.assertEqual((saved["reference_type"], saved["reference_id"]), ("Task", "task-id"))
        self.assertIn("Renew the licence", saved["content"])
        self.assertIn("[run run-7]", saved["content"])

    def test_a_retried_step_finds_its_comment_instead_of_writing_again(self):
        ctx = context(comments=[{"name": "comment-1", "content": "Urgent ... [run run-7]"}])
        result = task_follow_up.follow_up(ctx)
        self.assertTrue(result["output"]["alreadyWritten"])
        ctx.client.save_document.assert_not_called()

    def test_a_run_not_about_a_task_is_refused(self):
        with self.assertRaises(ValidationError):
            task_follow_up.follow_up(context(reference=None))


if __name__ == "__main__":
    unittest.main()
