package com.example.playwrightdemo.steps;

import com.baobab.core.Baobab;
import com.baobab.core.automation.*;
import com.baobab.rpa.WorkflowIdentity;

import java.util.List;
import java.util.Map;

/** Writes the findings back to the Task as a comment, once, even if this step is retried. */
public final class ReportStep implements AutomationStep {
    private final WorkflowIdentity identity;

    public ReportStep(WorkflowIdentity identity) { this.identity = identity; }

    public String implementation() { return identity.step("report"); }

    @SuppressWarnings("unchecked")
    public StepResult execute(AutomationStepContext context) {
        context.checkControl();
        var task = TaskRecords.task(context);
        var found = context.outputs().get("research");
        String marker = "[run " + context.metadata().get("runId") + "]";
        // An earlier attempt may have written the comment before it could report back: look before writing.
        var existing = Baobab.list("Comment", Map.of("reference_type", TaskRecords.TASK, "reference_id", task.get("id")), 200).stream()
                .filter(comment -> String.valueOf(comment.fieldValue("content")).contains(marker)).findFirst();
        var comment = existing.orElseGet(() -> Baobab.create("Comment", Map.of(
                "comment_type", "Comment", "reference_type", TaskRecords.TASK, "reference_id", task.get("id"),
                "comment_by", String.valueOf(context.metadata().get("actor")),
                "content", "Research on \"" + found.get("tag") + "\" " + marker + ":\n- "
                        + String.join("\n- ", (List<String>) found.get("quotes")) + "\nSource: " + found.get("source"))));
        return StepResult.completed("REPORTED", Map.of("comment", comment.getName(), "alreadyWritten", existing.isPresent()));
    }
}
