package com.baobab.server.api;

import com.baobab.core.security.BaobabFieldPolicies;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.server.authoring.BaobabDocumentAuthoringRecord;
import com.baobab.server.authoring.BaobabDocumentAuthoringService;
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

import static com.baobab.server.authoring.VantSchemaFields.FIELDTYPE_ATTACH;
import static com.baobab.server.authoring.VantSchemaFields.FIELDTYPE_SIGNATURE;
import static com.baobab.server.authoring.VantSchemaFields.indexFields;
import static com.baobab.server.authoring.VantSchemaFields.isTableField;
import static com.baobab.server.authoring.VantSchemaFields.text;

@Component
public class BaobabDocumentResponseFormatter {

    private static final Pattern FILE_ID_PATTERN = Pattern.compile("/api/core/files/([0-9a-fA-F\\-]{36})/");

    private final BaobabDocumentAuthoringService authoringService;
    private final BaobabFileService fileService;
    private final BaobabFieldPolicies fieldPolicies;

    public BaobabDocumentResponseFormatter(
            BaobabDocumentAuthoringService authoringService,
            BaobabFileService fileService,
            BaobabFieldPolicies fieldPolicies) {
        this.authoringService = authoringService;
        this.fileService = fileService;
        this.fieldPolicies = fieldPolicies;
    }

    public Map<String, Object> format(String documentType, Map<String, Object> payload) {
        if (payload == null || payload.isEmpty()) {
            return payload;
        }
        Map<String, Object> formatted = new LinkedHashMap<>(payload);
        formatted.keySet().removeAll(BaobabConstants.SECRET_FIELDS);
        authoringService.find(documentType)
                .ifPresent(authoring -> formatFields(authoring.vantSchema(), formatted));
        return fieldPolicies.beforeResponse(documentType, formatted);
    }

    @SuppressWarnings("unchecked")
    private void formatFields(JsonNode schema, Map<String, Object> payload) {
        Map<String, JsonNode> fieldIndex = indexFields(schema);
        for (Map.Entry<String, Object> entry : new ArrayList<>(payload.entrySet())) {
            JsonNode field = fieldIndex.get(entry.getKey());
            if (field == null || entry.getValue() == null) {
                continue;
            }
            String fieldtype = text(field, "fieldtype");
            if (isAttachField(fieldtype)) {
                payload.put(entry.getKey(), expandAttachment(entry.getValue()));
                continue;
            }
            if (isTableField(fieldtype) && entry.getValue() instanceof List<?> rows) {
                String childDocumentType = text(field, "options");
                if (childDocumentType == null || childDocumentType.isBlank()) {
                    continue;
                }
                JsonNode childSchema = authoringService.find(childDocumentType)
                        .map(BaobabDocumentAuthoringRecord::vantSchema)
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

    private boolean isAttachField(String fieldtype) {
        return FIELDTYPE_ATTACH.equalsIgnoreCase(fieldtype);
    }

    @SuppressWarnings("unused")
    private boolean isSignatureField(String fieldtype) {
        return FIELDTYPE_SIGNATURE.equalsIgnoreCase(fieldtype);
    }
}
