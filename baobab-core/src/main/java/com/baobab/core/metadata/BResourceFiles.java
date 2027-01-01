package com.baobab.core.metadata;

import com.baobab.core.exception.BaobabConfigurationException;
import java.util.List;
import java.util.Set;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * What a {@code .bresource.json} file holds: only what a person chose. Values Baobab works out itself (the standard
 * table name, the core and read-only flags, a label that is just the name in words) and defaults (false switches, empty values) are
 * left out, and come back the same when the file is read.
 */
public final class BResourceFiles {
    /** Worked out from the name and module on every read, so never written. */
    public static final Set<String> COMPUTED = Set.of("core_document", "authoring_editable", "read_only");
    /** Parts whose own keys are trimmed; values inside them (defaults, link filters) are kept as written. */
    private static final List<String> NESTED = List.of("tree");

    private BResourceFiles() {
    }

    /** A definition file is named after its document type, so a name changed inside it is a rename, which is refused. */
    public static BResourceDefinition requireFileName(BResourceDefinition definition, String fileName) {
        String expected = definition.resourceName() + ".bresource.json";
        if (fileName != null && fileName.endsWith(".bresource.json") && !fileName.equals(expected)) {
            throw new BaobabConfigurationException(fileName + ": a document type cannot be renamed.");
        }
        return definition;
    }

    /** The file content for {@code definition}. */
    public static ObjectNode content(BResourceDefinition definition, ObjectMapper mapper) {
        ObjectNode node = mapper.valueToTree(definition);
        COMPUTED.forEach(node::remove);
        node.remove("table_name");
        if (definition.resourceLabel().equals(BResourceDefinition.words(definition.resourceName()))) {
            node.remove("resource_label");
        }
        trim(node);
        for (String part : NESTED) {
            if (node.get(part) instanceof ObjectNode nested) trim(nested);
        }
        if (node.get("fields") != null) {
            for (JsonNode field : node.get("fields")) {
                if (field instanceof ObjectNode object) trim(object);
            }
        }
        if (node.get("indexes") != null) {
            for (JsonNode index : node.get("indexes")) {
                if (index instanceof ObjectNode object) trim(object);
            }
        }
        return node;
    }

    /** Drops this object's own switches that are off and keys that hold null: what they are when left out. */
    private static void trim(ObjectNode node) {
        node.properties().removeIf(entry -> entry.getValue().isNull()
                || !"default_value".equals(entry.getKey()) && entry.getValue().isBoolean() && !entry.getValue().booleanValue());
    }
}
