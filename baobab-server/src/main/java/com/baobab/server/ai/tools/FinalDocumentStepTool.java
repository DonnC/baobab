package com.baobab.server.ai.tools;

import com.baobab.core.ai.BaobabAiApproval;
import com.baobab.core.ai.BaobabAiTool;
import com.baobab.core.ai.BaobabAiToolContext;
import com.baobab.core.audit.AuditTrailService;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.service.BaobabFinalDocuments;
import com.baobab.server.api.AuthorizedDocumentWriter;
import java.util.Collection;
import java.util.Locale;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Submit, cancel or amend a final record for the user. The card shows the record as it is when they are asked, and
 * the server pins its status: if someone else submits or cancels it first, the step is refused.
 */
@Component
class FinalDocumentStepTool implements BaobabAiTool {
    static final String NAME = "finalDocumentStep";
    private static final Set<String> STEPS = Set.of(BaobabFinalDocuments.SUBMIT, BaobabFinalDocuments.CANCEL, BaobabFinalDocuments.AMEND);
    private static final int SHOWN = 6;

    private final BaobabFinalDocuments steps;
    private final AuthorizedDocumentWriter writer;
    private final AiRecords records;
    private final BResourceRegistry registry;

    FinalDocumentStepTool(BaobabFinalDocuments steps, AuthorizedDocumentWriter writer, AiRecords records, BResourceRegistry registry) {
        this.steps = steps;
        this.writer = writer;
        this.records = records;
        this.registry = registry;
    }

    @Override public String name() { return NAME; }

    @Override
    public String description() {
        return "Submit, cancel or amend a record of a final document type (one whose definition has submittable). Submit makes "
                + "a draft final: it can no longer change. Cancel marks a submitted record void "
                + "and needs a reason; it is refused while submitted records link to it. Amend makes a new draft from a "
                + "cancelled record, named with -1, -2. Each needs the user's submit, cancel or amend right on that type. "
                + "Records in a workflow are submitted by the workflow, not by hand. The user sees the record and confirms first.";
    }

    @Override
    public Map<String, Object> inputSchema() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("document_type", Map.of("type", "string", "description", "Document type"));
        properties.put("name", Map.of("type", "string", "description", "Record name"));
        properties.put("step", Map.of("type", "string", "enum", List.of("submit", "cancel", "amend"), "description", "What to do"));
        properties.put("reason", Map.of("type", "string", "description", "For cancel: why the record is void"));
        return Map.of("type", "object", "required", List.of("document_type", "name", "step"), "properties", properties);
    }

    @Override
    public BaobabAiApproval approval(Map<String, Object> input, BaobabAiToolContext context) {
        String type = text(input, "document_type", true);
        String name = text(input, "name", true);
        String step = step(input);
        BaobabDocument record = writer.find(type, name).orElseThrow(() -> new BaobabValidationException(type + " " + name + " was not found."));
        Map<String, Object> shown = new LinkedHashMap<>();
        String status = AuditTrailService.status(record);
        shown.put("Status", Map.of("before", status, "after", switch (step) {
            case BaobabFinalDocuments.SUBMIT -> "Submitted";
            case BaobabFinalDocuments.CANCEL -> "Cancelled";
            default -> status + " (a new draft is made)";
        }));
        String reason = text(input, "reason", false);
        if (reason != null) shown.put("Reason", Map.of("before", "", "after", reason));
        values(type, record).forEach((label, value) -> shown.put(label, Map.of("before", value, "after", value)));
        String verb = Character.toUpperCase(step.charAt(0)) + step.substring(1);
        return BaobabAiApproval.write(type, verb + " " + type + " " + record.getName(), shown).pinning(Map.of("status", status));
    }

    @Override
    public Object execute(Map<String, Object> input, BaobabAiToolContext context) {
        String type = text(input, "document_type", true);
        String name = text(input, "name", true);
        String pinned = text(input, "status", false);
        if (pinned == null) throw new BaobabValidationException("This step has no card behind it. Ask the user again.");
        BaobabDocument record = writer.find(type, name).orElseThrow(() -> new BaobabValidationException(type + " " + name + " was not found."));
        if (!pinned.equals(AuditTrailService.status(record))) {
            throw new BaobabValidationException(type + " " + name + " is now " + AuditTrailService.status(record) + "; read it again.");
        }
        BaobabDocument result = switch (step(input)) {
            case BaobabFinalDocuments.SUBMIT -> steps.submit(type, name);
            case BaobabFinalDocuments.CANCEL -> steps.cancel(type, name, text(input, "reason", true));
            default -> steps.amend(type, name);
        };
        return Map.of("name", result.getName(), "status", AuditTrailService.status(result));
    }

    private static String step(Map<String, Object> input) {
        String step = text(input, "step", true).toLowerCase(Locale.ROOT);
        if (!STEPS.contains(step)) throw new BaobabValidationException("step is submit, cancel or amend.");
        return step;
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
