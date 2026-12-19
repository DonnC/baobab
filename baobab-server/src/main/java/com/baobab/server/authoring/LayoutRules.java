package com.baobab.server.authoring;

import com.baobab.core.exception.BaobabValidationException;
import tools.jackson.databind.JsonNode;

import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;

/** What a form layout must be before it is saved. The form builder keeps to these; a layout written by hand may not. */
final class LayoutRules {
    private static final Pattern FIELDNAME = Pattern.compile("[a-z][a-z0-9_]{0,62}");
    private static final Pattern DOCUMENT_TYPE = Pattern.compile("[A-Za-z][A-Za-z0-9]{0,59}");

    private LayoutRules() {
    }

    static void requireValid(JsonNode layout) {
        if (layout == null || !layout.isObject() || !(layout.path("sections").isArray() || layout.path("steps").isArray())) {
            throw new BaobabValidationException("This is not a form layout: it has no sections or steps.");
        }
        Set<String> names = new HashSet<>();
        VantSchemaFields.forEachField(layout, field -> {
            String name = VantSchemaFields.text(field, "fieldname", "");
            if (!FIELDNAME.matcher(name).matches()) {
                throw new BaobabValidationException("The field " + VantSchemaFields.text(field, "label", "\"" + name + "\"")
                        + " needs a name of small letters, digits and underscores that starts with a letter, such as due_date.");
            }
            if (!names.add(name)) {
                throw new BaobabValidationException("Two fields are named " + name + ". Give one another name.");
            }
            if (VantSchemaFields.text(field, "fieldtype") == null) {
                throw new BaobabValidationException("The field " + name + " has no field type.");
            }
        });
    }

    /** The name becomes a table, a class and a file, so a new one has only letters and digits. */
    static void requireUsableName(String documentType) {
        if (!DOCUMENT_TYPE.matcher(documentType).matches()) {
            throw new BaobabValidationException("A document type is named with letters and digits, such as WorkOrder: \"" + documentType + "\".");
        }
    }
}
