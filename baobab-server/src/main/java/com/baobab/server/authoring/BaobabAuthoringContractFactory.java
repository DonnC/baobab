package com.baobab.server.authoring;

import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.metadata.BIndexDefinition;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BTreeSettings;
import com.baobab.core.schema.BaobabExtractedFieldContract;
import com.baobab.core.schema.BaobabExtractedSchemaContract;
import java.util.LinkedHashMap;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import tools.jackson.databind.node.ObjectNode;

import static com.baobab.core.utils.BaobabTextUtils.hasText;
import static com.baobab.core.utils.BaobabTextUtils.humanize;
import static com.baobab.core.utils.BaobabTextUtils.normalizedKey;
import static com.baobab.server.authoring.VantSchemaFields.forEachField;
import static com.baobab.server.authoring.VantSchemaFields.indexFields;
import static com.baobab.server.authoring.VantSchemaFields.text;

@Component
public class BaobabAuthoringContractFactory {

    private static final Set<String> VIRTUAL_BY_DEFAULT = Set.of(
            "table",
            "jsontable",
            "html",
            "text editor",
            "attach",
            "signature");

    private final ObjectMapper objectMapper;

    public BaobabAuthoringContractFactory(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public BaobabExtractedSchemaContract build(
            String documentType,
            JsonNode vantSchema,
            BaobabExtractedSchemaContract requestedContract) {
        Map<String, JsonNode> rawFieldsByName = indexFields(vantSchema);
        List<BaobabExtractedFieldContract> fields = hasFields(requestedContract)
                ? enrichRequestedFields(requestedContract.fields(), rawFieldsByName)
                : extractFields(vantSchema);

        // Only the open form knows whether such a field shows, so the server does not require it.
        Set<String> conditional = VantSchemaFields.conditionalFields(vantSchema);
        fields = fields.stream().map(field -> field.required() && conditional.contains(field.fieldname()) ? field.optional() : field).toList();

        JsonNode metadata = metadataNode(vantSchema);
        return new BaobabExtractedSchemaContract(
                documentType,
                resolveResourceLabel(documentType, vantSchema, requestedContract),
                resolveModule(vantSchema, requestedContract),
                resolveTableName(documentType, metadata, requestedContract),
                resolveTenantScoped(metadata, requestedContract),
                resolveAutoname(metadata, requestedContract),
                resolveTrackChanges(metadata, requestedContract),
                resolveUserCannotCreate(metadata, requestedContract),
                resolveVirtualDocument(metadata, requestedContract),
                resolvePersistenceAdapter(metadata, requestedContract),
                resolveIsChildTable(vantSchema, requestedContract),
                resolveSingle(metadata, requestedContract),
                resolveTrackViews(metadata, requestedContract),
                fields,
                resolveTree(metadata, requestedContract),
                resolveIndexes(metadata, requestedContract),
                resolveSubmittable(metadata, requestedContract));
    }

    /** Whether records become final on submit: sent with the contract, or kept in the form's metadata. */
    private boolean resolveSubmittable(JsonNode metadata, BaobabExtractedSchemaContract requestedContract) {
        return requestedContract != null && requestedContract.submittable()
                || metadata != null && metadata.path("submittable").asBoolean(false);
    }

    /** The indexes sent with the contract, or kept in the form's metadata as {@code indexes}; none when absent. */
    private List<BIndexDefinition> resolveIndexes(JsonNode metadata, BaobabExtractedSchemaContract requestedContract) {
        if (requestedContract != null && !requestedContract.indexes().isEmpty()) {
            return requestedContract.indexes();
        }
        JsonNode indexes = metadata == null ? null : metadata.get("indexes");
        if (indexes == null || !indexes.isArray() || indexes.isEmpty()) {
            return List.of();
        }
        try {
            return List.of(objectMapper.treeToValue(indexes, BIndexDefinition[].class));
        } catch (RuntimeException invalid) {
            throw new BaobabValidationException("The form's indexes are not valid: " + invalid.getMessage());
        }
    }

    /** The tree settings sent with the contract, or kept in the form's metadata as {@code tree}; none when absent. */
    private BTreeSettings resolveTree(JsonNode metadata, BaobabExtractedSchemaContract requestedContract) {
        if (requestedContract != null && requestedContract.tree() != null) {
            return requestedContract.tree();
        }
        JsonNode tree = metadata == null ? null : metadata.get("tree");
        if (tree == null || !tree.isObject() || !tree.path("parent_field").isString()
                || tree.path("parent_field").asString("").isBlank()) {
            return null;
        }
        try {
            return objectMapper.treeToValue(tree, BTreeSettings.class);
        } catch (RuntimeException invalid) {
            Throwable cause = invalid;
            while (cause.getCause() != null && !(cause instanceof BaobabConfigurationException)) cause = cause.getCause();
            throw new BaobabValidationException(cause.getMessage());
        }
    }

    public JsonNode stripDetachedClientScript(JsonNode schema) {
        if (schema == null || schema.isNull()) {
            return objectMapper.createObjectNode();
        }
        JsonNode copy = schema.deepCopy();
        if (copy.isObject()) {
            ((ObjectNode) copy).remove("client_script");
        }
        return copy;
    }

    public String extractInlineClientScript(JsonNode schema) {
        if (schema == null || schema.isNull()) {
            return null;
        }
        JsonNode script = schema.get("client_script");
        if (script == null || script.isNull()) {
            return null;
        }
        String value = script.asString("");
        return value == null || value.isBlank() ? null : value;
    }

    private boolean hasFields(BaobabExtractedSchemaContract contract) {
        return contract != null && contract.fields() != null && !contract.fields().isEmpty();
    }

    private List<BaobabExtractedFieldContract> enrichRequestedFields(
            List<BaobabExtractedFieldContract> requestedFields,
            Map<String, JsonNode> rawFieldsByName) {
        return requestedFields.stream()
                .map(field -> enrichField(field, rawFieldsByName.get(field.fieldname())))
                .toList();
    }

    private BaobabExtractedFieldContract enrichField(BaobabExtractedFieldContract field, JsonNode rawField) {
        String fieldname = field.fieldname();
        String label = hasText(field.label())
                ? field.label()
                : text(rawField, "label", humanize(fieldname));
        String fieldId = hasText(field.fieldId())
                ? field.fieldId()
                : text(rawField, "id", fieldname);
        String fieldtype = hasText(field.fieldtype())
                ? normalizeFieldType(field.fieldtype())
                : normalizeFieldType(text(rawField, "fieldtype", "Data"));
        boolean virtual = rawField != null
                ? resolveVirtual(rawField)
                : field.virtual();

        return new BaobabExtractedFieldContract(
                fieldId,
                fieldname,
                label,
                fieldtype,
                field.required(),
                field.defaultValue(),
                field.indexed(),
                field.inListView(),
                field.unique(),
                virtual,
                hasText(field.options()) ? field.options() : text(rawField, "options", null),
                hasText(field.fetchFrom()) ? field.fetchFrom() : text(rawField, "fetch_from", null),
                field.noCopy() || rawField != null && rawField.path("no_copy").asBoolean(false),
                field.precision() != null ? field.precision() : precision(rawField),
                field.linkFilters() != null ? field.linkFilters() : linkFilters(rawField));
    }

    private List<BaobabExtractedFieldContract> extractFields(JsonNode vantSchema) {
        List<BaobabExtractedFieldContract> fields = new ArrayList<>();
        forEachField(vantSchema, field -> {
            BaobabExtractedFieldContract extractedField = toExtractedField(field);
            if (extractedField != null) {
                fields.add(extractedField);
            }
        });
        return fields;
    }

    private BaobabExtractedFieldContract toExtractedField(JsonNode field) {
        String fieldname = text(field, "fieldname", null);
        String fieldtype = normalizeFieldType(text(field, "fieldtype", null));
        if (!hasText(fieldname) || !hasText(fieldtype) || "Button".equalsIgnoreCase(fieldtype)) {
            return null;
        }
        return new BaobabExtractedFieldContract(
                text(field, "id", fieldname),
                fieldname,
                text(field, "label", humanize(fieldname)),
                fieldtype,
                field.path("mandatory").asBoolean(field.path("reqd").asBoolean(false)),
                field.has("default") ? objectMapper.convertValue(field.get("default"), Object.class) : null,
                resolveIndexed(field),
                field.path("in_list_view").asBoolean(false),
                resolveUnique(field),
                resolveVirtual(field),
                text(field, "options", null),
                text(field, "fetch_from", null),
                field.path("no_copy").asBoolean(false),
                precision(field),
                linkFilters(field));
    }

    /** A Link's choice limits from the form builder (`link_config.filters`): field names and single values only. */
    private Map<String, Object> linkFilters(JsonNode field) {
        JsonNode filters = field == null ? null : field.path("link_config").path("filters");
        if (filters == null || !filters.isObject() || filters.isEmpty()) return null;
        Map<String, Object> limits = new LinkedHashMap<>();
        for (var entry : filters.properties()) {
            if (entry.getValue().isValueNode() && !entry.getValue().isNull()) {
                limits.put(entry.getKey(), objectMapper.convertValue(entry.getValue(), Object.class));
            }
        }
        return limits.isEmpty() ? null : limits;
    }

    /** A Float's decimal places from the form builder, when set. */
    private static Integer precision(JsonNode field) {
        return field != null && field.path("precision").isNumber() ? field.path("precision").asInt() : null;
    }

    private JsonNode metadataNode(JsonNode vantSchema) {
        return vantSchema == null ? null : vantSchema.path("metadata");
    }

    private String resolveResourceLabel(
            String documentType,
            JsonNode vantSchema,
            BaobabExtractedSchemaContract requestedContract) {
        if (requestedContract != null && hasText(requestedContract.resourceLabel())) {
            return requestedContract.resourceLabel();
        }
        // The layout's name is the document type; its readable label is kept in metadata.
        String label = text(metadataNode(vantSchema), "resource_label", null);
        if (!hasText(label)) label = text(vantSchema, "description", null); // the builder keeps the label here
        return hasText(label) ? label : text(vantSchema, "name", documentType);
    }

    private String resolveModule(JsonNode vantSchema, BaobabExtractedSchemaContract requestedContract) {
        if (requestedContract != null && hasText(requestedContract.module())) {
            return requestedContract.module();
        }
        return text(vantSchema, "module", null);
    }

    private String resolveTableName(
            String documentType,
            JsonNode metadata,
            BaobabExtractedSchemaContract requestedContract) {
        // Baobab names the table; a value sent from the form builder is not used.
        return BResourceDefinition.tableFor(documentType);
    }

    private boolean resolveTenantScoped(JsonNode metadata, BaobabExtractedSchemaContract requestedContract) {
        if (requestedContract != null && requestedContract.tenantScoped()) {
            return true;
        }
        return metadata == null || metadata.path("tenant_scoped").asBoolean(true);
    }

    private String resolveAutoname(JsonNode metadata, BaobabExtractedSchemaContract requestedContract) {
        if (requestedContract != null && hasText(requestedContract.autoname())) {
            return requestedContract.autoname();
        }
        return text(metadata, "autoname", null);
    }

    private boolean resolveTrackChanges(JsonNode metadata, BaobabExtractedSchemaContract requestedContract) {
        if (requestedContract != null && requestedContract.trackChanges()) {
            return true;
        }
        return metadata == null || metadata.path("track_changes").asBoolean(true);
    }

    private boolean resolveVirtualDocument(JsonNode metadata, BaobabExtractedSchemaContract requestedContract) {
        if (requestedContract != null && requestedContract.virtualDocument()) {
            return true;
        }
        return metadata != null && metadata.path("virtual_document").asBoolean(false);
    }

    private boolean resolveTrackViews(JsonNode metadata, BaobabExtractedSchemaContract requestedContract) {
        return requestedContract != null && requestedContract.trackViews()
                || metadata != null && metadata.path("track_views").asBoolean(false);
    }

    private boolean resolveSingle(JsonNode metadata, BaobabExtractedSchemaContract requestedContract) {
        if (requestedContract != null && requestedContract.single()) {
            return true;
        }
        return metadata != null && metadata.path("single").asBoolean(false);
    }

    private boolean resolveUserCannotCreate(JsonNode metadata, BaobabExtractedSchemaContract requestedContract) {
        if (requestedContract != null && requestedContract.userCannotCreate()) {
            return true;
        }
        return metadata != null && metadata.path("user_cannot_create").asBoolean(false);
    }

    private String resolvePersistenceAdapter(JsonNode metadata, BaobabExtractedSchemaContract requestedContract) {
        if (requestedContract != null && hasText(requestedContract.persistenceAdapter())) {
            return requestedContract.persistenceAdapter();
        }
        return text(metadata, "persistence_adapter", null);
    }

    private boolean resolveIsChildTable(JsonNode vantSchema, BaobabExtractedSchemaContract requestedContract) {
        if (requestedContract != null && requestedContract.isChildTable()) {
            return true;
        }
        return vantSchema != null && vantSchema.path("is_child_table").asBoolean(false);
    }

    private boolean resolveIndexed(JsonNode field) {
        JsonNode baobab = field.path("baobab");
        return baobab.path("index").asBoolean(field.path("indexed").asBoolean(false));
    }

    private boolean resolveUnique(JsonNode field) {
        JsonNode baobab = field.path("baobab");
        return baobab.path("unique").asBoolean(field.path("unique").asBoolean(false));
    }

    private boolean resolveVirtual(JsonNode field) {
        JsonNode baobab = field.path("baobab");
        if (baobab.has("virtual")) {
            return baobab.path("virtual").asBoolean(false);
        }
        if (field.has("virtual")) {
            return field.path("virtual").asBoolean(false);
        }
        String normalizedFieldType = normalizedKey(text(field, "fieldtype", ""));
        return VIRTUAL_BY_DEFAULT.contains(normalizedFieldType);
    }

    private String normalizeFieldType(String fieldtype) {
        return "Table".equals(fieldtype) ? "JSONTable" : fieldtype;
    }

}
