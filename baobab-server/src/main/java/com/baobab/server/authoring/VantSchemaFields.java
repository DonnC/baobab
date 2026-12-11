package com.baobab.server.authoring;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;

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
        String text = value.asText();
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
}
