"""An external bot that works with Baobab documents over REST: it comments on urgent Tasks.

It needs the Task app in Baobab. Without it, the polling trigger stays idle and the bot never runs.
"""
from baobab_rpa import ValidationError, completed

IMPLEMENTATIONS = ("follow_up",)


def follow_up(ctx):
    ctx.check_control()
    if ctx.metadata.get("referenceType") != "Task" or not ctx.metadata.get("referenceId"):
        raise ValidationError("NOT_ABOUT_A_TASK", "This bot follows up a Task; start it from one")
    task = ctx.client.get_document("Task", ctx.metadata["referenceId"])
    marker = f"[run {ctx.run_id}]"
    # A retried step must not comment twice: look for this run's comment first.
    for comment in ctx.client.list_documents("Comment", reference_type="Task", reference_id=str(task["id"]), limit=200):
        if marker in str(comment.get("content", "")):
            return completed("FOLLOWED_UP", {"comment": comment["name"], "alreadyWritten": True})
    comment = ctx.client.save_document("Comment", {
        "comment_type": "Comment", "reference_type": "Task", "reference_id": str(task["id"]),
        "comment_by": ctx.metadata.get("actor", "automation"),
        "content": f"Urgent and still open: \"{task.get('subject', task['name'])}\". Who is on it? {marker}"})
    return completed("FOLLOWED_UP", {"comment": comment["name"], "alreadyWritten": False})
