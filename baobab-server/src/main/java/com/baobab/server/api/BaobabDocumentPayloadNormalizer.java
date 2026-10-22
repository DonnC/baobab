package com.baobab.server.api;

import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.server.authoring.BaobabDocTypeAuthoringRecord;
import com.baobab.server.authoring.BaobabDocTypeAuthoringService;
import com.baobab.server.files.BaobabFileService;
import com.baobab.server.files.BaobabInlineFileUploadCommand;
import com.baobab.server.files.BaobabStoredMediaResponse;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Component
public class BaobabDocumentPayloadNormalizer {

    private static final String FIELDTYPE_ATTACH = "Attach";
    private static final String FIELDTYPE_SIGNATURE = "Signature";
    private static final String FIELDTYPE_CHILD_TABLE = "ChildTable";
    private static final String FIELDTYPE_TABLE = "Table";
    private static final String FIELDTYPE_JSON_TABLE = "JSONTable";
    private static final String DEFAULT_SIGNATURE_EXTENSION = "png";
    private static final String DEFAULT_INLINE_EXTENSION = "bin";
    private static final String DEFAULT_SIGNATURE_MIME = "image/png";
    private static final String DATA_URL_PREFIX = "data:";
    private static final String DATA_URL_BASE64_MARKER = ";base64,";

    private final BaobabDocTypeAuthoringService authoringService;
    private final BaobabFileService fileService;

    public BaobabDocumentPayloadNormalizer(
            BaobabDocTypeAuthoringService authoringService,
            BaobabFileService fileService) {
        this.authoringService = authoringService;
        this.fileService = fileService;
    }

    public Map<String, Object> normalize(
            String documentType,
            Map<String, Object> payload,
            UUID documentId,
            String attachmentDraftId) {
        Map<String, Object> normalized = new LinkedHashMap<>();
        if (payload == null || payload.isEmpty()) {
            return normalized;
        }

        normalized.putAll(payload);
        Optional<BaobabDocTypeAuthoringRecord> authoring = authoringService.find(documentType);
        if (authoring.isEmpty()) {
            normalized.remove(BaobabConstants.FileStorage.SAVE_PAYLOAD_ATTACHMENT_DRAFT_ID);
            return normalized;
        }

        normalizeFields(
                authoring.get().vantSchema(),
                documentType,
                normalized,
                documentId,
                attachmentDraftId,
                authoring.get().vantSchema().path("metadata"));
        normalized.remove(BaobabConstants.FileStorage.SAVE_PAYLOAD_ATTACHMENT_DRAFT_ID);
        return normalized;
    }

    @SuppressWarnings("unchecked")
    private void normalizeFields(
            JsonNode schema,
            String documentType,
            Map<String, Object> payload,
            UUID documentId,
            String attachmentDraftId,
            JsonNode formMetadata) {
        Map<String, JsonNode> fieldIndex = indexFields(schema);
        for (Map.Entry<String, Object> entry : new ArrayList<>(payload.entrySet())) {
            JsonNode field = fieldIndex.get(entry.getKey());
            if (field == null || entry.getValue() == null) {
                continue;
            }
            String fieldtype = textValue(field, "fieldtype");
            if (isAttachField(fieldtype)) {
                payload.put(entry.getKey(), normalizeStoredMediaValue(
                        documentType,
                        entry.getKey(),
                        entry.getValue(),
                        field,
                        formMetadata,
                        documentId,
                        attachmentDraftId));
                continue;
            }
            if (isSignatureField(fieldtype)) {
                payload.put(entry.getKey(), normalizeSignatureValue(
                        documentType,
                        entry.getKey(),
                        entry.getValue(),
                        field,
                        formMetadata,
                        documentId,
                        attachmentDraftId));
                continue;
            }
            if (isTableField(fieldtype) && entry.getValue() instanceof List<?> rows) {
                String childDocumentType = textValue(field, "options");
                if (childDocumentType == null || childDocumentType.isBlank()) {
                    continue;
                }
                List<Object> normalizedRows = new ArrayList<>(rows.size());
                for (Object row : rows) {
                    if (row instanceof Map<?, ?> rawRow) {
                        Map<String, Object> childPayload = new LinkedHashMap<>();
                        rawRow.forEach((key, value) -> childPayload.put(String.valueOf(key), value));
                        JsonNode childSchema = authoringService.find(childDocumentType)
                                .map(BaobabDocTypeAuthoringRecord::vantSchema)
                                .orElse(null);
                        if (childSchema != null) {
                            normalizeFields(
                                    childSchema,
                                    childDocumentType,
                                    childPayload,
                                    documentId,
                                    attachmentDraftId,
                                    childSchema.path("metadata"));
                        }
                        normalizedRows.add(childPayload);
                    } else {
                        normalizedRows.add(row);
                    }
                }
                payload.put(entry.getKey(), normalizedRows);
            }
        }
    }

    private Object normalizeStoredMediaValue(
            String documentType,
            String fieldname,
            Object value,
            JsonNode field,
            JsonNode formMetadata,
            UUID documentId,
            String attachmentDraftId) {
        if (value instanceof String textValue) {
            if (isDataUrl(textValue)) {
                return storeInlineMedia(documentType, fieldname, textValue, field, formMetadata, documentId, attachmentDraftId);
            }
            return textValue;
        }
        if (value instanceof Map<?, ?> mediaPayload) {
            Object url = mediaPayload.get("url");
            if (url != null && !url.toString().isBlank()) {
                return url.toString();
            }
            Object fileId = mediaPayload.get("fileId");
            if (fileId != null && !fileId.toString().isBlank()) {
                try {
                    return fileService.getMedia(UUID.fromString(fileId.toString())).url();
                } catch (IllegalArgumentException exception) {
                    throw new BaobabValidationException("Invalid file id for field " + fieldname);
                }
            }
        }
        return value;
    }

    private Object normalizeSignatureValue(
            String documentType,
            String fieldname,
            Object value,
            JsonNode field,
            JsonNode formMetadata,
            UUID documentId,
            String attachmentDraftId) {
        if (value instanceof String textValue) {
            if (textValue.isBlank()) {
                return textValue;
            }
            if (isDataUrl(textValue)) {
                return storeInlineMedia(documentType, fieldname, textValue, field, formMetadata, documentId, attachmentDraftId);
            }
            return textValue;
        }
        if (value instanceof Map<?, ?> mediaPayload) {
            Object url = mediaPayload.get("url");
            if (url != null && !url.toString().isBlank()) {
                return url.toString();
            }
        }
        return value;
    }

    private String storeInlineMedia(
            String documentType,
            String fieldname,
            String dataUrl,
            JsonNode field,
            JsonNode formMetadata,
            UUID documentId,
            String attachmentDraftId) {
        ParsedDataUrl parsed = parseDataUrl(dataUrl);
        String extension = fileExtension(parsed.contentType());
        String fileName = buildFileName(documentType, fieldname, extension);
        BaobabStoredMediaResponse storedMedia = fileService.uploadInline(new BaobabInlineFileUploadCommand(
                documentType,
                documentId == null ? null : documentId.toString(),
                attachmentDraftId,
                resolvePrivateFlag(field, formMetadata),
                resolveFolderPath(field, formMetadata),
                resolveStorageProvider(field, formMetadata),
                fileName,
                parsed.contentType(),
                parsed.content()));
        return storedMedia.url();
    }

    private ParsedDataUrl parseDataUrl(String dataUrl) {
        if (!isDataUrl(dataUrl)) {
            throw new BaobabValidationException("Inline media payload must be a valid base64 data URL");
        }
        String header = dataUrl.substring(DATA_URL_PREFIX.length(), dataUrl.indexOf(','));
        String base64Content = dataUrl.substring(dataUrl.indexOf(',') + 1);
        String contentType = header.replace(DATA_URL_BASE64_MARKER, "");
        if (contentType.isBlank()) {
            contentType = DEFAULT_SIGNATURE_MIME;
        }
        try {
            return new ParsedDataUrl(contentType, Base64.getDecoder().decode(base64Content));
        } catch (IllegalArgumentException exception) {
            throw new BaobabValidationException("Inline media payload is not valid base64");
        }
    }

    private boolean isDataUrl(String value) {
        return value != null
                && value.startsWith(DATA_URL_PREFIX)
                && value.contains(DATA_URL_BASE64_MARKER);
    }

    private String buildFileName(String documentType, String fieldname, String extension) {
        String safeDocumentType = sanitizeFileName(documentType);
        String safeFieldName = sanitizeFileName(fieldname);
        return safeDocumentType
                + "-"
                + safeFieldName
                + "-"
                + Instant.now().toEpochMilli()
                + "."
                + extension;
    }

    private String sanitizeFileName(String value) {
        if (value == null || value.isBlank()) {
            return "document";
        }
        return value.replaceAll("[^A-Za-z0-9_-]", "-");
    }

    private String fileExtension(String contentType) {
        if (contentType == null || contentType.isBlank()) {
            return DEFAULT_INLINE_EXTENSION;
        }
        int slashIndex = contentType.indexOf('/');
        if (slashIndex < 0 || slashIndex == contentType.length() - 1) {
            return DEFAULT_INLINE_EXTENSION;
        }
        String extension = contentType.substring(slashIndex + 1).toLowerCase(Locale.ROOT);
        int suffixIndex = extension.indexOf('+');
        if (suffixIndex >= 0) {
            extension = extension.substring(0, suffixIndex);
        }
        return extension.isBlank() ? DEFAULT_SIGNATURE_EXTENSION : extension;
    }

    private boolean resolvePrivateFlag(JsonNode field, JsonNode formMetadata) {
        JsonNode baobabConfig = field.path("baobab");
        JsonNode attachConfig = field.path("attach_config");
        return booleanValue(
                firstText(
                        baobabConfig.path("is_private"),
                        attachConfig.path("is_private"),
                        formMetadata.path("file_upload_private")),
                true);
    }

    private String resolveFolderPath(JsonNode field, JsonNode formMetadata) {
        JsonNode baobabConfig = field.path("baobab");
        JsonNode attachConfig = field.path("attach_config");
        return nullableText(
                firstText(
                        baobabConfig.path("folder_path"),
                        attachConfig.path("folder_path"),
                        formMetadata.path("file_upload_folder")));
    }

    private String resolveStorageProvider(JsonNode field, JsonNode formMetadata) {
        JsonNode baobabConfig = field.path("baobab");
        JsonNode attachConfig = field.path("attach_config");
        return nullableText(
                firstText(
                        baobabConfig.path("storage_provider"),
                        attachConfig.path("storage_provider"),
                        formMetadata.path("file_upload_storage_provider")));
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
            List<JsonNode> stepSections = new ArrayList<>();
            for (JsonNode step : schema.path("steps")) {
                JsonNode sections = step.path("sections");
                if (sections.isArray()) {
                    sections.forEach(stepSections::add);
                }
            }
            if (stepSections.isEmpty()) {
                return null;
            }
            com.fasterxml.jackson.databind.node.ArrayNode mergedSections =
                    com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.arrayNode();
            stepSections.forEach(mergedSections::add);
            return mergedSections;
        }
        return schema.path("sections");
    }

    private boolean isAttachField(String fieldtype) {
        return FIELDTYPE_ATTACH.equalsIgnoreCase(fieldtype);
    }

    private boolean isSignatureField(String fieldtype) {
        return FIELDTYPE_SIGNATURE.equalsIgnoreCase(fieldtype);
    }

    private boolean isTableField(String fieldtype) {
        return FIELDTYPE_CHILD_TABLE.equalsIgnoreCase(fieldtype)
                || FIELDTYPE_TABLE.equalsIgnoreCase(fieldtype)
                || FIELDTYPE_JSON_TABLE.equalsIgnoreCase(fieldtype);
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

    private String firstText(JsonNode... candidates) {
        for (JsonNode candidate : candidates) {
            if (candidate == null || candidate.isMissingNode() || candidate.isNull()) {
                continue;
            }
            if (candidate.isBoolean() || candidate.isNumber()) {
                return candidate.asText();
            }
            String text = candidate.asText();
            if (text != null && !text.isBlank()) {
                return text;
            }
        }
        return null;
    }

    private String nullableText(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private boolean booleanValue(String value, boolean fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        return !"false".equalsIgnoreCase(value.trim());
    }

    private record ParsedDataUrl(String contentType, byte[] content) {
    }
}
