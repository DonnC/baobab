package com.baobab.server.authoring;

import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.JsonNode;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import tools.jackson.databind.node.ArrayNode;

/**
 * Reads fields out of a Vant form schema: sections (or the sections of each step of a stepper),
 * their columns, nested columns and the fields inside them.
 */
public final class VantSchemaFields {

    public static final String FIELDTYPE_ATTACH = "Attach";
    public static final String FIELDTYPE_SIGNATURE = "Signature";
    public static final String FIELDTYPE_HTML = "Html";

    private VantSchemaFields() {
    }

    /** Visits every field node in form order. */
    public static void forEachField(JsonNode schema, Consumer<JsonNode> visitor) {
        if (schema == null || schema.isMissingNode() || schema.isNull()) {
            return;
        }
        if (schema.path("is_stepper").asBoolean(false) && schema.path("steps").isArray()) {
            for (JsonNode step : schema.path("steps")) {
                forEachSectionField(step.path("sections"), visitor);
            }
            return;
        }
        forEachSectionField(schema.path("sections"), visitor);
    }

    /** Fields whose required mark depends on the form: hidden ones, and those with a condition on them, their section or step. */
    public static Set<String> conditionalFields(JsonNode schema) {
        Set<String> names = new HashSet<>();
        if (schema == null) {
            return names;
        }
        for (JsonNode step : schema.path("steps")) {
            collectHideable(step.path("sections"), hideable(step), names);
        }
        collectHideable(schema.path("sections"), false, names);
        return names;
    }

    private static void collectHideable(JsonNode sections, boolean hidden, Set<String> names) {
        for (JsonNode section : sections) {
            boolean all = hidden || hideable(section);
            forEachColumnField(section.path("columns"), field -> {
                if ((all || hideable(field) || text(field, "mandatory_depends_on") != null) && text(field, "fieldname") != null) {
                    names.add(text(field, "fieldname"));
                }
            });
        }
    }

    private static boolean hideable(JsonNode node) {
        return text(node, "depends_on") != null || node.path("hidden").asBoolean(false);
    }

    /** Field nodes keyed by fieldname; fields without a name are left out. */
    public static Map<String, JsonNode> indexFields(JsonNode schema) {
        Map<String, JsonNode> index = new LinkedHashMap<>();
        forEachField(schema, field -> {
            String fieldname = text(field, "fieldname");
            if (fieldname != null) {
                index.put(fieldname, field);
            }
        });
        return index;
    }

    /** A child-row field, whichever of the table field types the form uses. */
    public static boolean isTableField(String fieldtype) {
        return "ChildTable".equalsIgnoreCase(fieldtype)
                || "Table".equalsIgnoreCase(fieldtype)
                || "JSONTable".equalsIgnoreCase(fieldtype);
    }

    /** Non-blank text of {@code field} on {@code node}, or null. */
    public static String text(JsonNode node, String field) {
        return text(node, field, null);
    }

    public static String text(JsonNode node, String field, String fallback) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return fallback;
        }
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return fallback;
        }
        String text = value.asString("");
        return text == null || text.isBlank() ? fallback : text;
    }

    private static void forEachSectionField(JsonNode sections, Consumer<JsonNode> visitor) {
        if (sections.isArray()) {
            sections.forEach(section -> forEachColumnField(section.path("columns"), visitor));
        }
    }

    private static void forEachColumnField(JsonNode columns, Consumer<JsonNode> visitor) {
        if (!columns.isArray()) {
            return;
        }
        for (JsonNode column : columns) {
            JsonNode fields = column.path("fields");
            if (fields.isArray()) {
                fields.forEach(visitor);
            }
            forEachColumnField(column.path("columns"), visitor);
        }
    }

    /** A form's Help tab: a step titled Help, or one whose id is {@code help} or ends with {@code -help}. */
    static boolean isHelpStep(JsonNode step) {
        String id = text(step, "id", "");
        return "help".equalsIgnoreCase(text(step, "title", "").trim()) || id.equals("help") || id.endsWith("-help");
    }

    /** Whether a tabbed form has a Help tab that is not its last; read only, so a cached form is never changed. */
    static boolean helpOutOfPlace(JsonNode form) {
        JsonNode steps = form == null ? null : form.get("steps");
        if (steps == null || !steps.isArray() || steps.size() < 2) return false;
        for (int i = 0; i < steps.size() - 1; i++) if (isHelpStep(steps.get(i))) return true;
        return false;
    }

    /** Moves a tabbed form's Help tab to the end, whatever other tabs it has. Returns whether anything moved. */
    static boolean helpLast(JsonNode form) {
        if (!helpOutOfPlace(form) || !(form.get("steps") instanceof ArrayNode steps)) return false;
        List<JsonNode> help = new ArrayList<>();
        List<JsonNode> rest = new ArrayList<>();
        steps.forEach(step -> (isHelpStep(step) ? help : rest).add(step));
        steps.removeAll();
        rest.forEach(steps::add);
        help.forEach(steps::add);
        return true;
    }

    /** The last tab that is not Help, where fields added to a form belong; {@code null} for a form without tabs. */
    static JsonNode lastContentStep(JsonNode form) {
        JsonNode steps = form.path("steps");
        for (int i = steps.size() - 1; i >= 0; i--) if (!isHelpStep(steps.get(i))) return steps.get(i);
        return steps.isEmpty() ? null : steps.get(steps.size() - 1);
    }
}
