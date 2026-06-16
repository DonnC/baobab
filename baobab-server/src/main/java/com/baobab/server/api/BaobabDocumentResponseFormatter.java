package com.baobab.server.api;

import com.baobab.server.authoring.BaobabDocTypeAuthoringRecord;
import com.baobab.server.authoring.BaobabDocTypeAuthoringService;
import com.baobab.server.files.BaobabFileService;
import com.baobab.server.files.BaobabStoredMediaResponse;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class BaobabDocumentResponseFormatter {

    private static final String FIELDTYPE_ATTACH = "Attach";
    private static final String FIELDTYPE_SIGNATURE = "Signature";
    private static final String FIELDTYPE_CHILD_TABLE = "ChildTable";
    private static final String FIELDTYPE_TABLE = "Table";
    private static final String FIELDTYPE_JSON_TABLE = "JSONTable";
    private static final Pattern FILE_ID_PATTERN = Pattern.compile("/api/core/files/([0-9a-fA-F\\-]{36})/");

    private final BaobabDocTypeAuthoringService authoringService;
    private final BaobabFileService fileService;

    public BaobabDocumentResponseFormatter(
            BaobabDocTypeAuthoringService authoringService,
            BaobabFileService fileService) {
        this.authoringService = authoringService;
        this.fileService = fileService;
    }

    public Map<String, Object> format(String documentType, Map<String, Object> payload) {
        if (payload == null || payload.isEmpty()) {
            return payload;
        }
        Optional<BaobabDocTypeAuthoringRecord> authoring = authoringService.find(documentType);
        if (authoring.isEmpty()) {
            return payload;
        }
        Map<String, Object> formatted = new LinkedHashMap<>(payload);
        formatFields(authoring.get().vantSchema(), formatted);
        return formatted;
    }

    @SuppressWarnings("unchecked")
    private void formatFields(JsonNode schema, Map<String, Object> payload) {
        Map<String, JsonNode> fieldIndex = indexFields(schema);
        for (Map.Entry<String, Object> entry : new ArrayList<>(payload.entrySet())) {
            JsonNode field = fieldIndex.get(entry.getKey());
            if (field == null || entry.getValue() == null) {
                continue;
            }
            String fieldtype = textValue(field, "fieldtype");
            if (isAttachField(fieldtype)) {
                payload.put(entry.getKey(), expandAttachment(entry.getValue()));
                continue;
            }
            if (isTableField(fieldtype) && entry.getValue() instanceof List<?> rows) {
                String childDocumentType = textValue(field, "options");
                if (childDocumentType == null || childDocumentType.isBlank()) {
                    continue;
                }
                JsonNode childSchema = authoringService.find(childDocumentType)
                        .map(BaobabDocTypeAuthoringRecord::vantSchema)
                        .orElse(null);
                if (childSchema == null) {
                    continue;
                }
                List<Object> formattedRows = new ArrayList<>(rows.size());
                for (Object row : rows) {
                    if (row instanceof Map<?, ?> rawRow) {
                        Map<String, Object> childPayload = new LinkedHashMap<>();
                        rawRow.forEach((key, value) -> childPayload.put(String.valueOf(key), value));
                        formatFields(childSchema, childPayload);
                        formattedRows.add(childPayload);
                    } else {
                        formattedRows.add(row);
                    }
                }
                payload.put(entry.getKey(), formattedRows);
            }
        }
    }

    private Object expandAttachment(Object value) {
        if (value instanceof Map<?, ?> || !(value instanceof String textValue) || textValue.isBlank()) {
            return value;
        }
        Optional<UUID> fileId = extractFileId(textValue);
        if (fileId.isEmpty()) {
            return value;
        }
        try {
            return toPayload(fileService.getMedia(fileId.get()));
        } catch (Exception exception) {
            return value;
        }
    }

    private Map<String, Object> toPayload(BaobabStoredMediaResponse media) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("name", media.name());
        payload.put("url", media.url());
        payload.put("size", media.size());
        payload.put("type", media.type());
        payload.put("fileId", media.fileId());
        payload.put("metadata", media.metadata());
        payload.put("downloadUrl", media.downloadUrl());
        return payload;
    }

    private Optional<UUID> extractFileId(String value) {
        Matcher matcher = FILE_ID_PATTERN.matcher(value);
        if (!matcher.find()) {
            return Optional.empty();
        }
        return Optional.of(UUID.fromString(matcher.group(1)));
    }

    private Map<String, JsonNode> indexFields(JsonNode schema) {
        Map<String, JsonNode> index = new LinkedHashMap<>();
        JsonNode sections = collectSections(schema);
        if (sections == null || !sections.isArray()) {
            return index;
        }
        sections.forEach(section -> indexColumns(section.path("columns"), index));
        return index;
    }

    private void indexColumns(JsonNode columns, Map<String, JsonNode> index) {
        if (columns == null || !columns.isArray()) {
            return;
        }
        for (JsonNode column : columns) {
            JsonNode fields = column.path("fields");
            if (fields.isArray()) {
                for (JsonNode field : fields) {
                    String fieldname = textValue(field, "fieldname");
                    if (fieldname != null && !fieldname.isBlank()) {
                        index.put(fieldname, field);
                    }
                }
            }
            indexColumns(column.path("columns"), index);
        }
    }

    private JsonNode collectSections(JsonNode schema) {
        if (schema == null || schema.isMissingNode() || schema.isNull()) {
            return null;
        }
        if (schema.path("is_stepper").asBoolean(false) && schema.path("steps").isArray()) {
            com.fasterxml.jackson.databind.node.ArrayNode mergedSections =
                    com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.arrayNode();
            for (JsonNode step : schema.path("steps")) {
                JsonNode sections = step.path("sections");
                if (sections.isArray()) {
                    sections.forEach(mergedSections::add);
                }
            }
            return mergedSections;
        }
        return schema.path("sections");
    }

    private String textValue(JsonNode node, String field) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return null;
        }
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        String text = value.asText();
        return text == null || text.isBlank() ? null : text;
    }

    private boolean isAttachField(String fieldtype) {
        return FIELDTYPE_ATTACH.equalsIgnoreCase(fieldtype);
    }

    @SuppressWarnings("unused")
    private boolean isSignatureField(String fieldtype) {
        return FIELDTYPE_SIGNATURE.equalsIgnoreCase(fieldtype);
    }

    private boolean isTableField(String fieldtype) {
        return FIELDTYPE_CHILD_TABLE.equalsIgnoreCase(fieldtype)
                || FIELDTYPE_TABLE.equalsIgnoreCase(fieldtype)
                || FIELDTYPE_JSON_TABLE.equalsIgnoreCase(fieldtype);
    }
}
