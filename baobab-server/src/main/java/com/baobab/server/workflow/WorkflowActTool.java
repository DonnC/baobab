package com.baobab.server.workflow;

import com.baobab.core.ai.BaobabAiApproval;
import com.baobab.core.ai.BaobabAiTool;
import com.baobab.core.ai.BaobabAiToolContext;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.exception.BaobabWorkflowException;
import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.workflow.BaobabWorkflows;
import com.baobab.server.ai.tools.AiRecords;
import com.baobab.server.api.AuthorizedDocumentWriter;
import java.util.Collection;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A workflow decision for the user, such as Approve or Return. The card is made from the record as it is when the user
 * is asked: it names the step and revision and shows the record's main values, and the server pins that step. If the
 * request moves on, is returned or is resubmitted before the user allows it, the decision is refused, whatever step
 * the model sends.
 */
@Component
class WorkflowActTool implements BaobabAiTool {
    static final String NAME = "workflowAct";
    private static final int SHOWN = 6;

    private final BaobabWorkflows workflows;
    private final AuthorizedDocumentWriter writer;
    private final AiRecords records;
    private final BResourceRegistry registry;

    WorkflowActTool(BaobabWorkflows workflows, AuthorizedDocumentWriter writer, AiRecords records, BResourceRegistry registry) {
        this.workflows = workflows;
        this.writer = writer;
        this.records = records;
        this.registry = registry;
    }

    @Override public String name() { return NAME; }

    @Override
    public String description() {
        return "Take a workflow action on a record for the user, such as Approve, Reject or Return for corrections. Only "
                + "actions workflowRecord lists for the user work (its actions, or its manage list: Hold, Release, Reassign); "
                + "give a reason when the action needs one, and for Reassign the person's email. A delegate's decision counts "
                + "for the person they stand in for. Pass the step workflowRecord returned. The user sees the record's values and "
                + "confirms first, and the decision is recorded as theirs. If the request changed since it was read, or changes "
                + "before they confirm, it is refused and they look again.";
    }

    @Override
    public Map<String, Object> inputSchema() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("document_type", Map.of("type", "string", "description", "Document type"));
        properties.put("name", Map.of("type", "string", "description", "Record name"));
        properties.put("action", Map.of("type", "string", "description", "Action name, such as Approve"));
        properties.put("step", Map.of("type", "string", "description", "The step value workflowRecord returned for this record"));
        properties.put("reason", Map.of("type", "string", "description", "Reason, when the action needs one"));
        properties.put("to", Map.of("type", "string", "description", "For Reassign: the email of the person who may decide it"));
        return Map.of("type", "object", "required", List.of("document_type", "name", "action", "step"), "properties", properties);
    }

    @Override
    public BaobabAiApproval approval(Map<String, Object> input, BaobabAiToolContext context) {
        String type = text(input, "document_type", true);
        String name = text(input, "name", true);
        String action = text(input, "action", true);
        BaobabWorkflows.Status status = workflows.status(type, name)
                .orElseThrow(() -> new BaobabValidationException(name + " is not in a workflow."));
        if (status.step() == null) throw new BaobabValidationException(name + " is " + status.state() + "; nothing is waiting for a decision.");
        // The decision is about the request as the caller read it: if it moved on since, nobody is asked about it.
        String read = text(input, "step", true);
        if (!read.equals(status.step()))
            throw new BaobabWorkflowException(BaobabWorkflowException.Reason.STALE,
                    "This request moved on since it was read. Read it again with workflowRecord.");
        Map<String, Object> shown = new LinkedHashMap<>();
        shown.put("Step", pair(status.state() + " (revision " + status.revision() + ")"));
        String reason = text(input, "reason", false);
        if (reason != null) shown.put("Reason", Map.of("before", "", "after", reason));
        String to = text(input, "to", false);
        if (to != null) shown.put("Pass to", Map.of("before", "", "after", to));
        writer.find(type, name).ifPresent(document -> values(type, document).forEach((label, value) -> shown.put(label, pair(value))));
        return BaobabAiApproval.write(type, action + " " + type + " " + name, shown).pinning(Map.of("step", status.step()));
    }

    @Override
    public Object execute(Map<String, Object> input, BaobabAiToolContext context) {
        String step = text(input, "step", false);
        // Only a card the user saw pins a step; a call without one never decides anything.
        if (step == null) throw new BaobabValidationException("This decision has no card behind it. Ask the user again.");
        return workflows.act(text(input, "document_type", true), text(input, "name", true), text(input, "action", true),
                new BaobabWorkflows.Act(text(input, "reason", false), step, null, text(input, "to", false)));
    }

    /** The record's list columns, or its first filled fields, as the assistant may see them, by label. */
    private Map<String, Object> values(String type, BaobabDocument document) {
        Map<String, Object> view = records.view(type, document);
        Map<String, Object> out = new LinkedHashMap<>();
        List<BFieldDefinition> fields = registry.find(type).map(definition -> definition.fields()).orElse(List.of());
        boolean listed = fields.stream().anyMatch(field -> field.inListView() && view.get(field.fieldname()) != null);
        for (BFieldDefinition field : fields) {
            if (out.size() >= SHOWN) break;
            if (listed && !field.inListView()) continue;
            Object value = view.get(field.fieldname());
            if (value == null || value instanceof Map<?, ?> || value instanceof Collection<?> || String.valueOf(value).isBlank()) continue;
            out.put(field.label() == null || field.label().isBlank() ? field.fieldname() : field.label(), value);
        }
        return out;
    }

    private static Map<String, Object> pair(Object value) {
        return Map.of("before", value, "after", value);
    }

    private static String text(Map<String, Object> input, String key, boolean required) {
        Object value = input.get(key);
        String text = value == null ? null : String.valueOf(value).trim();
        if (text == null || text.isEmpty()) {
            if (required) throw new BaobabValidationException("Give " + key + ".");
            return null;
        }
        return text;
    }
}
