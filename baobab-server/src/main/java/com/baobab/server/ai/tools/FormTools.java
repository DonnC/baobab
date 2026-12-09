package com.baobab.server.ai.tools;

import com.baobab.core.ai.BaobabAiTool;
import com.baobab.core.ai.BaobabAiToolContext;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * Suggests values for the record the user has open, saved or new. Nothing is saved: Desk shows the values with an Apply button
 * that fills the form, and the user saves it as usual.
 */
@Component
public class FormTools implements BaobabAiTool {
    public static final String NAME = "propose_field_values";
    private final AiRecords records;

    public FormTools(AiRecords records) {
        this.records = records;
    }

    public String name() { return NAME; }

    public String description() {
        return "Suggest values for fields of the record the user has open. The user reviews them and applies them to "
                + "the form; nothing is saved until they save. Prefer this over create_record or update_record in a chat beside a form.";
    }

    public Map<String, Object> inputSchema() {
        return AiSchemas.object(List.of("values"), "values", AiSchemas.anyObject("Field values by fieldname"),
                "reason", AiSchemas.string("One sentence on why"));
    }

    @Override
    public boolean available(BaobabAiToolContext context) { return context.formChat(); }

    public Object execute(Map<String, Object> input, BaobabAiToolContext context) {
        Map<String, Object> values = records.writable(context.documentType(), AiSchemas.map(input, "values"));
        return Map.of("proposed", values, "status", "shown to the user, who decides whether to apply it");
    }
}
