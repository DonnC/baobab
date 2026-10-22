package com.baobab.server.authoring;

import com.baobab.core.schema.BaobabExtractedFieldContract;
import com.baobab.core.schema.BaobabExtractedSchemaContract;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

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
        Map<String, JsonNode> rawFieldsByName = indexRawFields(vantSchema);
        List<BaobabExtractedFieldContract> fields = hasFields(requestedContract)
                ? enrichRequestedFields(requestedContract.fields(), rawFieldsByName)
                : extractFields(vantSchema);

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
                resolveIsChildDoctype(vantSchema, requestedContract),
                fields);
    }

    public JsonNode stripDetachedClientScript(JsonNode schema) {
        if (schema == null || schema.isNull()) {
            return objectMapper.createObjectNode();
        }
        JsonNode copy = schema.deepCopy();
        if (copy.isObject()) {
            ((com.fasterxml.jackson.databind.node.ObjectNode) copy).remove("client_script");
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
        String value = script.asText();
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
                : rawText(rawField, "label", humanize(fieldname));
        String fieldId = hasText(field.fieldId())
                ? field.fieldId()
                : rawText(rawField, "id", fieldname);
        String fieldtype = hasText(field.fieldtype())
                ? normalizeFieldType(field.fieldtype())
                : normalizeFieldType(rawText(rawField, "fieldtype", "Data"));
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
                hasText(field.options()) ? field.options() : rawText(rawField, "options", null));
    }

    private List<BaobabExtractedFieldContract> extractFields(JsonNode vantSchema) {
        List<BaobabExtractedFieldContract> fields = new ArrayList<>();
        JsonNode sections = collectSections(vantSchema);
        if (sections == null || !sections.isArray()) {
            return fields;
        }
        for (JsonNode section : sections) {
            walkColumns(section.path("columns"), fields);
        }
        return fields;
    }

    private void walkColumns(JsonNode columns, List<BaobabExtractedFieldContract> fields) {
        if (columns == null || !columns.isArray()) {
            return;
        }
        for (JsonNode column : columns) {
            JsonNode columnFields = column.path("fields");
            if (columnFields.isArray()) {
                for (JsonNode field : columnFields) {
                    BaobabExtractedFieldContract extractedField = toExtractedField(field);
                    if (extractedField != null) {
                        fields.add(extractedField);
                    }
                }
            }
            walkColumns(column.path("columns"), fields);
        }
    }

    private BaobabExtractedFieldContract toExtractedField(JsonNode field) {
        String fieldname = rawText(field, "fieldname", null);
        String fieldtype = normalizeFieldType(rawText(field, "fieldtype", null));
        if (!hasText(fieldname) || !hasText(fieldtype) || "Button".equalsIgnoreCase(fieldtype)) {
            return null;
        }
        return new BaobabExtractedFieldContract(
                rawText(field, "id", fieldname),
                fieldname,
                rawText(field, "label", humanize(fieldname)),
                fieldtype,
                field.path("mandatory").asBoolean(field.path("reqd").asBoolean(false)),
                field.has("default") ? objectMapper.convertValue(field.get("default"), Object.class) : null,
                resolveIndexed(field),
                field.path("in_list_view").asBoolean(false),
                resolveUnique(field),
                resolveVirtual(field),
                rawText(field, "options", null));
    }

    private Map<String, JsonNode> indexRawFields(JsonNode vantSchema) {
        Map<String, JsonNode> index = new LinkedHashMap<>();
        JsonNode sections = collectSections(vantSchema);
        if (sections == null || !sections.isArray()) {
            return index;
        }
        for (JsonNode section : sections) {
            indexColumns(section.path("columns"), index);
        }
        return index;
    }

    private void indexColumns(JsonNode columns, Map<String, JsonNode> index) {
        if (columns == null || !columns.isArray()) {
            return;
        }
        for (JsonNode column : columns) {
            JsonNode columnFields = column.path("fields");
            if (columnFields.isArray()) {
                for (JsonNode field : columnFields) {
                    String fieldname = rawText(field, "fieldname", null);
                    if (hasText(fieldname)) {
                        index.put(fieldname, field);
                    }
                }
            }
            indexColumns(column.path("columns"), index);
        }
    }

    private JsonNode collectSections(JsonNode vantSchema) {
        if (vantSchema == null || vantSchema.isNull()) {
            return null;
        }
        if (vantSchema.path("is_stepper").asBoolean(false) && vantSchema.path("steps").isArray()) {
            var sections = objectMapper.createArrayNode();
            for (JsonNode step : vantSchema.path("steps")) {
                JsonNode stepSections = step.path("sections");
                if (stepSections.isArray()) {
                    stepSections.forEach(sections::add);
                }
            }
            return sections;
        }
        return vantSchema.path("sections");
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
        return rawText(vantSchema, "name", documentType);
    }

    private String resolveModule(JsonNode vantSchema, BaobabExtractedSchemaContract requestedContract) {
        if (requestedContract != null && hasText(requestedContract.module())) {
            return requestedContract.module();
        }
        return rawText(vantSchema, "module", null);
    }

    private String resolveTableName(
            String documentType,
            JsonNode metadata,
            BaobabExtractedSchemaContract requestedContract) {
        if (requestedContract != null && hasText(requestedContract.tableName())) {
            return requestedContract.tableName();
        }
        String metadataValue = rawText(metadata, "table_name", null);
        if (hasText(metadataValue)) {
            return metadataValue;
        }
        return "tab" + documentType.replaceAll("[^A-Za-z0-9]", "");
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
        return rawText(metadata, "autoname", null);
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
        return rawText(metadata, "persistence_adapter", null);
    }

    private boolean resolveIsChildDoctype(JsonNode vantSchema, BaobabExtractedSchemaContract requestedContract) {
        if (requestedContract != null && requestedContract.isChildDoctype()) {
            return true;
        }
        return vantSchema != null && vantSchema.path("is_child_doctype").asBoolean(false);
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
        String normalizedFieldType = normalized(rawText(field, "fieldtype", ""));
        return VIRTUAL_BY_DEFAULT.contains(normalizedFieldType);
    }

    private String rawText(JsonNode node, String field, String fallback) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return fallback;
        }
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return fallback;
        }
        String text = value.asText();
        return hasText(text) ? text : fallback;
    }

    private String normalizeFieldType(String fieldtype) {
        return "Table".equals(fieldtype) ? "JSONTable" : fieldtype;
    }

    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private String humanize(String fieldname) {
        if (!hasText(fieldname)) {
            return "";
        }
        String[] parts = fieldname.split("_");
        StringBuilder builder = new StringBuilder();
        for (String part : parts) {
            if (part.isBlank()) {
                continue;
            }
            if (builder.length() > 0) {
                builder.append(' ');
            }
            builder.append(part.substring(0, 1).toUpperCase(Locale.ROOT))
                    .append(part.substring(1));
        }
        return builder.toString();
    }

    private String normalized(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }
}
