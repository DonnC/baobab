package com.baobab.server.authoring;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

import java.util.List;
import java.util.function.Function;

/**
 * Gives each table of a form its columns from the child document's own form, so a row dialog shows the same labels,
 * help, conditions and sections as the child's form does. A table that already lists its columns keeps them.
 */
final class ChildTableColumns {

    private static final List<String> KEPT = List.of("id", "fieldname", "label", "fieldtype", "mandatory", "hidden",
            "in_list_view", "default", "options", "regex", "read_only", "description", "placeholder", "depends_on",
            "link_config", "attach_config", "fetch_from", "no_copy", "unique", "indexed");

    private ChildTableColumns() {
    }

    /** A copy of the form with columns filled in, or the form itself when it has no table without columns. */
    static JsonNode fill(JsonNode form, Function<String, JsonNode> childForm) {
        if (form == null || !form.isObject()) return form;
        ObjectNode copy = (ObjectNode) form.deepCopy();
        boolean changed = sections(copy.path("sections"), childForm);
        for (JsonNode step : copy.path("steps")) changed |= sections(step.path("sections"), childForm);
        return changed ? copy : form;
    }

    private static boolean sections(JsonNode sections, Function<String, JsonNode> childForm) {
        boolean changed = false;
        for (JsonNode section : sections)
            for (JsonNode column : section.path("columns"))
                for (JsonNode field : column.path("fields"))
                    if (field instanceof ObjectNode table && "ChildTable".equals(table.path("fieldtype").asString(""))
                            && table.path("table_fields").isEmpty() && !table.path("options").asString("").isBlank()) {
                        JsonNode child = childForm.apply(table.path("options").asString(""));
                        if (child == null) continue;
                        table.set("table_fields", columns(child));
                        changed = true;
                    }
        return changed;
    }

    /** The child form's fields in order, each with its section as a heading and the section's condition added to its own. */
    private static ArrayNode columns(JsonNode child) {
        ArrayNode columns = JsonNodeFactory.instance.arrayNode();
        for (JsonNode section : child.path("sections")) {
            String label = section.path("label").asString("");
            boolean heading = !label.isBlank() && !(section.path("id").asString("").startsWith("generated_") && label.equals("Main"));
            String shownWhen = section.path("depends_on").asString("");
            for (JsonNode column : section.path("columns"))
                for (JsonNode field : column.path("fields")) {
                    ObjectNode out = columns.addObject();
                    for (String key : KEPT) if (field.has(key)) out.set(key, field.get(key));
                    String own = field.path("depends_on").asString("");
                    if (!shownWhen.isBlank()) out.put("depends_on", own.isBlank() ? shownWhen : "(" + shownWhen + ") && (" + own + ")");
                    if (heading) {
                        ObjectNode group = out.putObject("group");
                        group.put("label", label);
                        if (!section.path("description").asString("").isBlank()) group.put("description", section.path("description").asString(""));
                        if (section.path("collapsible").asBoolean(false)) group.put("collapsible", true);
                        if (section.path("collapsed").asBoolean(false)) group.put("collapsed", true);
                    }
                }
        }
        return columns;
    }
}
