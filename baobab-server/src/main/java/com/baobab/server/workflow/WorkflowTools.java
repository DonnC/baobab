package com.baobab.server.workflow;

import com.baobab.core.Baobab;
import com.baobab.core.ai.BaobabAiTools;
import com.baobab.core.security.BaobabRecordAccess;
import com.baobab.core.utils.BaobabJsonUtils;
import com.baobab.core.workflow.BaobabWorkflows;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What the assistant knows and can do with workflows, as the signed-in user. Every read goes through the same service
 * as Desk, so it sees only records and people the user may see; deciding asks the user first and is recorded as theirs.
 */
@BaobabAiTools
class WorkflowTools {
    private final BaobabWorkflows workflows;
    private final WorkflowCatalog catalog;

    WorkflowTools(BaobabWorkflows workflows, WorkflowCatalog catalog) {
        this.workflows = workflows;
        this.catalog = catalog;
    }

    @Tool(description = "The approval workflow of a document type, as its app ships it: states, who approves each "
            + "(roles, how many, vetoes), routes with their conditions, returns and reasons. Use it to explain how a "
            + "request gets approved. Empty when the document has no workflow or the user may not read it.")
    public Map<String, Object> workflowDefinition(@ToolParam(description = "Document type, such as Timesheet") String documentType) {
        if (!Baobab.can(documentType, BaobabRecordAccess.READ)) return Map.of();
        return catalog.source(documentType).map(BaobabJsonUtils::toMap).orElse(Map.of());
    }

    @Tool(description = "Where one record is in its workflow and why: state, round, revision, who is still needed "
            + "(\"Credit Committee 1 of 2\"), how long it has waited, what the user may do now or why not, and its "
            + "journey step by step with each decision and reason. Use it for \"why is X stuck\" and \"what happened to X\".")
    public Map<String, Object> workflowRecord(@ToolParam(description = "Document type") String documentType,
            @ToolParam(description = "Record name") String name) {
        Map<String, Object> answer = new LinkedHashMap<>();
        workflows.status(documentType, name).ifPresent(status -> {
            answer.put("status", status);
            answer.put("journey", workflows.journey(documentType, name, 0));
        });
        return answer;
    }

    @Tool(description = "The path a request would take, without touching any record: give field values as a JSON "
            + "object, such as {\"amount\": 2000000}. Use it for \"who would approve a 2M loan\".")
    public BaobabWorkflows.Route workflowPreview(@ToolParam(description = "Document type") String documentType,
            @ToolParam(description = "Field values as a JSON object") String values) {
        return workflows.preview(documentType, values == null || values.isBlank() ? Map.of() : BaobabJsonUtils.toMap(values));
    }

    @Tool(description = "Records waiting for the user's decision, oldest first, with how many there are in all, and the "
            + "user's five most recent decisions.")
    public Map<String, Object> myApprovals() {
        List<BaobabWorkflows.Task> tasks = workflows.pending(BaobabWorkflows.Pending.mine());
        return Map.of("count", workflows.pendingCount(), "first", tasks, "recently_decided", workflows.decided(5, 0));
    }

    @Tool(description = "Take a workflow action on a record for the user, such as Approve, Reject or Return for "
            + "corrections. Only actions workflowRecord lists for the user work; give a reason when the action needs "
            + "one. The user confirms first, and the decision is recorded as theirs.", requiresConfirmation = true)
    public BaobabWorkflows.Result workflowAct(@ToolParam(description = "Document type") String documentType,
            @ToolParam(description = "Record name") String name, @ToolParam(description = "Action name") String action,
            @ToolParam(description = "Reason, when the action needs one", required = false) String reason) {
        return workflows.act(documentType, name, action, new BaobabWorkflows.Act(reason, null, null));
    }
}
