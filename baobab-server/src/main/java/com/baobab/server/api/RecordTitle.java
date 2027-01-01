package com.baobab.server.api;

import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BResourceDefinition;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** What people call a record: its naming field, a title-like field, or else its name. */
public final class RecordTitle {
    private RecordTitle() {}

    /** Pass values a field policy has already been applied to. */
    public static String of(BResourceDefinition definition, Map<String, Object> payload) {
        String autoname = definition.autoname() == null ? "" : definition.autoname().trim();
        if (autoname.startsWith("field:")) {
            String fieldname = autoname.substring("field:".length()).trim();
            String value = valueAsString(payload, fieldname);
            if (value != null && !value.isBlank()) {
                return value;
            }
        }

        for (BFieldDefinition field : definition.fields()) {
            if (field.label() == null) {
                continue;
            }
            String normalizedFieldtype = field.fieldtype() == null ? "" : field.fieldtype().toValue();
            if (!normalizedFieldtype.equals("data") && !normalizedFieldtype.equals("text")) {
                continue;
            }
            String label = field.label().trim().toLowerCase(Locale.ROOT);
            if (!List.of("title", "name", "display name", "full name", "subject", "label", "description").contains(label)) {
                continue;
            }
            String value = valueAsString(payload, field.fieldname());
            if (value != null && !value.isBlank()) {
                return value;
            }
        }

        return valueAsString(payload, "name");
    }

    /** Whether the document says which field names its records; without one, records are called by their id. */
    public static boolean hasTitleField(BResourceDefinition definition) {
        String autoname = definition.autoname() == null ? "" : definition.autoname().trim();
        if (autoname.startsWith("field:")) return true;
        return definition.fields().stream().anyMatch(field -> field.label() != null && field.fieldtype() != null
                && List.of("data", "text").contains(field.fieldtype().toValue())
                && List.of("title", "name", "display name", "full name", "subject", "label", "description").contains(field.label().trim().toLowerCase(Locale.ROOT)));
    }

    /** The fields that name a record, most telling first: the naming field, then title-like fields. */
    public static List<String> titleFields(BResourceDefinition definition) {
        List<String> found = new ArrayList<>();
        String autoname = definition.autoname() == null ? "" : definition.autoname().trim();
        if (autoname.startsWith("field:")) found.add(autoname.substring("field:".length()).trim());
        for (BFieldDefinition field : definition.fields()) {
            if (field.label() == null || field.fieldtype() == null || !List.of("data", "text").contains(field.fieldtype().toValue())) continue;
            if (List.of("title", "name", "display name", "full name", "subject", "label", "description").contains(field.label().trim().toLowerCase(Locale.ROOT))
                    && !found.contains(field.fieldname())) found.add(field.fieldname());
        }
        return found;
    }

    private static String valueAsString(Map<String, Object> payload, String key) {
        Object value = payload.get(key);
        return value == null ? null : value.toString();
    }
}
