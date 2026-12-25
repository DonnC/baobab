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
    private final WorkflowEditorController editor;
    private final com.baobab.core.service.WorkflowService records;

    private final com.baobab.server.ai.tools.AiRecords visible;
    private final com.baobab.core.metadata.BResourceRegistry registry;

    WorkflowTools(BaobabWorkflows workflows, WorkflowCatalog catalog, WorkflowEditorController editor,
            com.baobab.core.service.WorkflowService records, com.baobab.server.ai.tools.AiRecords visible,
            com.baobab.core.metadata.BResourceRegistry registry) {
        this.visible = visible;
        this.registry = registry;
        this.workflows = workflows;
        this.catalog = catalog;
        this.editor = editor;
        this.records = records;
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
    @com.baobab.core.ai.BaobabAiReadsRecords("Read where a record is in its workflow")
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
            + "user's five most recent decisions. Each record has a summary of up to three of its list columns, such as "
            + "the amount. Optionally only one document type, one step, or records whose title or name contains a text.")
    @com.baobab.core.ai.BaobabAiReadsRecords("Read your approvals")
    public Map<String, Object> myApprovals(@ToolParam(description = "Document type, or empty for all", required = false) String documentType,
            @ToolParam(description = "Step name, such as Credit Committee, or empty", required = false) String step,
            @ToolParam(description = "Text the title or name contains, or empty", required = false) String search) {
        List<BaobabWorkflows.Task> tasks = workflows.pending(new BaobabWorkflows.Pending(blank(documentType), false, 50, 0, blank(step), blank(search)))
                .stream().map(t -> new BaobabWorkflows.Task(t.documentType(), t.name(), title(t.documentType(), t.name(), t.title()), t.state(), t.round(),
                        t.entered(), t.due(), t.overdue(), t.step(), t.approve(), summary(t.documentType(), t.summary()))).toList();
        BaobabWorkflows.Count count = workflows.pendingCount();
        List<BaobabWorkflows.Done> decided = workflows.decided(5, 0).stream().map(d -> new BaobabWorkflows.Done(d.documentType(), d.name(),
                title(d.documentType(), d.name(), d.title()), d.state(), d.action(), d.decision(), d.reason(), d.at())).toList();
        // "more": there are more than were counted, so say "at least".
        return Map.of("count", count.count(), "more", count.more(), "first", tasks, "recently_decided", decided);
    }

    @Tool(description = "For people who manage workflows: open requests of the document types they manage, oldest "
            + "first, to find work that is stuck. problem: all, held (put on hold), overdue (past its due time), "
            + "with_maker (returned for changes), no_approver (nobody now in its groups can still get it through). Each "
            + "says where it is, who it waits for and since when. Empty when the user manages no workflows.")
    @com.baobab.core.ai.BaobabAiReadsRecords("Read open workflow requests")
    public List<BaobabWorkflows.Request> workflowRequests(@ToolParam(description = "all, held, overdue, with_maker or no_approver") String problem,
            @ToolParam(description = "Document type, or empty for all", required = false) String documentType) {
        BaobabWorkflows.Problem which;
        try {
            which = BaobabWorkflows.Problem.valueOf((problem == null || problem.isBlank() ? "all" : problem).trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException wrong) {
            which = BaobabWorkflows.Problem.ALL;
        }
        return workflows.requests(new BaobabWorkflows.Requests(blank(documentType), which, 50, 0)).stream()
                .map(r -> new BaobabWorkflows.Request(r.documentType(), r.name(), title(r.documentType(), r.name(), r.title()), r.state(), r.kind(),
                        r.maker(), r.entered(), r.due(), r.overdue(), r.held(), r.waitingFor(), r.noApprover())).toList();
    }

    // AI Settings can hide fields from the assistant. Workflow rows show a title and a few list columns, so a hidden
    // field must not come back through them: its summary entry is dropped, and the title falls back to the record's name
    // when the field it may come from is hidden.
    private Map<String, Object> summary(String documentType, Map<String, Object> summary) {
        java.util.Set<String> hidden = visible.hidden(documentType);
        if (hidden.isEmpty() || summary == null) return summary;
        java.util.Set<String> labels = new java.util.HashSet<>();
        registry.find(documentType).ifPresent(definition -> definition.fields().stream().filter(f -> hidden.contains(f.fieldname()))
                .forEach(f -> { labels.add(f.fieldname()); if (f.label() != null) labels.add(f.label()); }));
        Map<String, Object> kept = new LinkedHashMap<>(summary);
        kept.keySet().removeIf(labels::contains);
        return kept;
    }

    private String title(String documentType, String name, String title) {
        java.util.Set<String> hidden = visible.hidden(documentType);
        if (hidden.isEmpty()) return title;
        boolean titleMayBeHidden = registry.find(documentType).map(definition -> {
            String autoname = definition.autoname() == null ? "" : definition.autoname().trim();
            if (autoname.startsWith("field:") && hidden.contains(autoname.substring(6).trim())) return true;
            return definition.fields().stream().anyMatch(f -> hidden.contains(f.fieldname()) && f.fieldtype() != null
                    && (f.fieldtype().toValue().equals("data") || f.fieldtype().toValue().equals("text")));
        }).orElse(false);
        return titleMayBeHidden ? name : title;
    }

    private static String blank(String text) {
        return text == null || text.isBlank() ? null : text.trim();
    }

    @Tool(description = "Take a workflow action on a record for the user, such as Approve, Reject or Return for "
            + "corrections. Only actions workflowRecord lists for the user work (its actions, or its manage list: Hold, "
            + "Release, Reassign); give a reason when the action needs one, and for Reassign the person's email. A "
            + "delegate's decision counts for the person they stand in for. The user confirms first, and the decision is "
            + "recorded as theirs. Pass the step workflowRecord returned: if the request moved on, was returned or was "
            + "resubmitted since, the action is refused and the user must look again.", requiresConfirmation = true)
    public BaobabWorkflows.Result workflowAct(@ToolParam(description = "Document type") String documentType,
            @ToolParam(description = "Record name") String name, @ToolParam(description = "Action name") String action,
            @ToolParam(description = "The step value workflowRecord returned for this record") String step,
            @ToolParam(description = "Reason, when the action needs one", required = false) String reason,
            @ToolParam(description = "For Reassign: the email of the person who may decide it", required = false) String to) {
        // The decision is tied to the step the user was shown, so a card left open cannot approve a later revision.
        if (step == null || step.isBlank())
            throw new com.baobab.core.exception.BaobabValidationException("Call workflowRecord first and pass its step, so the decision applies to what the user saw.");
        return workflows.act(documentType, name, action, new BaobabWorkflows.Act(reason, step.trim(), null, to));
    }

    @Tool(description = "What a new workflow may use, before drafting one: the documents the user may set workflows up "
            + "for, role names, the chosen document's fields (link fields to User can approve as 'field:<name>') and the "
            + "installed app rules. Call it with the document first, so the draft names real roles and fields.")
    public WorkflowEditorController.Options workflowSetupOptions(
            @ToolParam(description = "Document type the workflow routes, such as Loan Application", required = false) String documentType) {
        return editor.options(documentType);
    }

    @Tool(description = "Draft an approval workflow from a conversation, as a Draft Workflow record the user then "
            + "reviews in Desk under Settings > Workflows; it never publishes. Steps rows: step_name, kind "
            + "(Draft|Review|Corrections|Final; first is Draft), outcome (Approved|Rejected, required on every Final step; ask "
            + "the user when the name leaves it unclear), combine (All agree|Any one "
            + "group agree), due (8 hours, 3 days, 1 week; or 8h, 3d, 1w), editable_fields (list), help. Approvers rows: step (a Review step), who "
            + "('role:<Role>', 'field:<fieldname>' or 'rule:<rule>'), how_many (1, 2, all or 51%), count_rejections "
            + "(true turns the veto off), scope (an installed scope rule: only the people responsible for the record). "
            + "Moves rows: from_steps (list), to_step, action (button label), needs_reason, when_field/when_operator/"
            + "when_value and _2 and _3 (up to three conditions that must all hold) or when_rule (an installed condition "
            + "rule instead), check_rule (an installed check rule run before the move; conditional moves from a step go first), "
            + "after (Back to whoever returned it|Start approval again, for returns), help. Give name to update the "
            + "user's own draft. Returns the record, its route in words and any problems to fix before publishing. "
            + "The user confirms first.", requiresConfirmation = true)
    public Map<String, Object> workflowDraft(@ToolParam(description = "Workflow name, such as Loan Approval") String workflowName,
            @ToolParam(description = "Document type it routes") String documentType,
            @ToolParam(description = "Steps rows as a JSON list") String steps,
            @ToolParam(description = "Approvers rows as a JSON list") String approvers,
            @ToolParam(description = "Moves rows as a JSON list") String moves,
            @ToolParam(description = "One line on what it is for", required = false) String description,
            @ToolParam(description = "Name of the user's existing draft to update", required = false) String name) {
        if (!Baobab.can(com.baobab.core.utils.BaobabConstants.Resources.WORKFLOW, BaobabRecordAccess.WRITE))
            return Map.of("error", "You may not set up workflows.");
        com.baobab.core.document.Workflow row = name == null || name.isBlank() ? new com.baobab.core.document.Workflow()
                : records.getList(com.baobab.core.utils.BaobabConstants.Resources.WORKFLOW, List.of(new com.baobab.core.persistence.FilterCriterion(
                        "name", com.baobab.core.persistence.SqlFilterOperator.EQ, name)), 1, 0).stream().findFirst()
                .orElseThrow(() -> new com.baobab.core.exception.BaobabValidationException("Workflow " + name + " does not exist."));
        if (!com.baobab.core.document.Workflow.DRAFT.equals(row.getStatus() == null ? com.baobab.core.document.Workflow.DRAFT : row.getStatus()))
            return Map.of("error", "Only a draft can change. Duplicate the published workflow in Desk first.");
        row.setResourceType(com.baobab.core.utils.BaobabConstants.Resources.WORKFLOW);
        row.setWorkflowName(workflowName);
        row.setDocumentType(documentType);
        if (description != null) row.setDescription(description);
        row.setEditor(com.baobab.core.document.Workflow.GUIDED);
        row.setSteps(BaobabJsonUtils.fromJson(steps, List.class));
        row.setApprovers(BaobabJsonUtils.fromJson(approvers, List.class));
        row.setMoves(BaobabJsonUtils.fromJson(moves, List.class));
        com.baobab.core.document.Workflow saved = row.getName() == null
                ? records.insert(com.baobab.core.utils.BaobabConstants.Resources.WORKFLOW, row) : records.save(row);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("name", saved.getName());
        result.put("open", "/desk/documents/Workflow/" + saved.getName());
        result.put("route", saved.getRoute());
        result.put("problems", catalog.validate(BaobabJsonUtils.fromJson(saved.getDefinition(), tools.jackson.databind.JsonNode.class)));
        return result;
    }
}
