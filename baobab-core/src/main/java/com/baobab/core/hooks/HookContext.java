package com.baobab.core.hooks;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import org.springframework.beans.BeanWrapper;
import org.springframework.beans.BeanWrapperImpl;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Execution metadata and lifecycle state passed to document hooks.
 */
public final class HookContext {

    private final String tenantId;
    private final String userId;
    private final Set<String> roles;
    private final String requestId;
    private final boolean systemMode;
    private final BaobabDocument document;
    private final BaobabDocument oldDocument;
    private final HookEvent event;
    private final Map<String, Object> metadata;
    private final Map<String, Object> sharedState;

    private HookContext(
            String tenantId,
            String userId,
            Set<String> roles,
            String requestId,
            boolean systemMode,
            BaobabDocument document,
            BaobabDocument oldDocument,
            HookEvent event,
            Map<String, Object> metadata,
            Map<String, Object> sharedState) {
        this.tenantId = tenantId;
        this.userId = userId;
        this.roles = roles == null ? Set.of() : Set.copyOf(roles);
        this.requestId = requestId == null || requestId.isBlank() ? UUID.randomUUID().toString() : requestId;
        this.systemMode = systemMode;
        this.document = document;
        this.oldDocument = oldDocument;
        this.event = event;
        this.metadata = metadata == null ? Map.of() : Map.copyOf(new LinkedHashMap<>(metadata));
        this.sharedState = sharedState == null ? new ConcurrentHashMap<>() : sharedState;
    }

    public static HookContext fromTenantContext(
            BaobabDocument document,
            BaobabDocument oldDocument,
            HookEvent event,
            Map<String, Object> metadata) {
        TenantExecution execution = TenantContext.current()
                .orElseGet(() -> new TenantExecution(null, null, Set.of(), true));
        return new HookContext(
                execution.tenantId(),
                execution.userId(),
                execution.roles(),
                com.baobab.core.audit.AuditExecutionContext.current().map(state -> state.requestId).orElse(null),
                execution.systemMode(),
                document,
                oldDocument,
                event,
                metadata,
                new ConcurrentHashMap<>());
    }

    public static HookContext fromTenantContext(Map<String, Object> metadata) {
        return fromTenantContext(null, null, null, metadata);
    }

    public HookContext forEvent(HookEvent event) {
        return new HookContext(
                tenantId,
                userId,
                roles,
                requestId,
                systemMode,
                document,
                oldDocument,
                event,
                metadata,
                sharedState);
    }

    public String tenantId() {
        return tenantId;
    }

    public String userId() {
        return userId;
    }

    public String requestId() {
        return requestId;
    }

    public Set<String> roles() {
        return roles;
    }

    public boolean systemMode() {
        return systemMode;
    }

    public HookEvent event() {
        return event;
    }

    public BaobabDocument document() {
        return document;
    }

    public BaobabDocument oldDocument() {
        return oldDocument;
    }

    public Map<String, Object> metadata() {
        return metadata;
    }

    public Map<String, Object> sharedState() {
        return sharedState;
    }

    public String documentType() {
        if (document == null) {
            Object metadataType = metadata.get("documentType");
            return metadataType == null ? null : metadataType.toString();
        }
        if (document.getResourceType() != null && !document.getResourceType().isBlank()) {
            return document.getResourceType();
        }
        return document.getClass().getSimpleName();
    }

    public UUID documentId() {
        return document == null ? null : document.getId();
    }

    public String documentName() {
        return document == null ? null : document.getName();
    }

    public UUID oldDocumentId() {
        return oldDocument == null ? null : oldDocument.getId();
    }

    public String oldDocumentName() {
        return oldDocument == null ? null : oldDocument.getName();
    }

    @SuppressWarnings("unchecked")
    public <T extends BaobabDocument> T doc(Class<T> type) {
        if (document == null) {
            return null;
        }
        return type.cast(document);
    }

    @SuppressWarnings("unchecked")
    public <T extends BaobabDocument> T oldDoc(Class<T> type) {
        if (oldDocument == null) {
            return null;
        }
        return type.cast(oldDocument);
    }

    public boolean hasChanged(String fieldName) {
        if (oldDocument == null) {
            return true;
        }
        Object oldValue = readFieldValue(oldDocument, fieldName);
        Object newValue = readFieldValue(document, fieldName);
        return !Objects.equals(oldValue, newValue);
    }

    public <T> T value(String fieldName, Class<T> targetType) {
        return castValue(readFieldValue(document, fieldName), targetType);
    }

    public <T> T oldValue(String fieldName, Class<T> targetType) {
        return castValue(readFieldValue(oldDocument, fieldName), targetType);
    }

    private Object readFieldValue(BaobabDocument source, String fieldName) {
        if (source == null || fieldName == null || fieldName.isBlank()) {
            return null;
        }

        BeanWrapper wrapper = new BeanWrapperImpl(source);
        if (wrapper.isReadableProperty(fieldName)) {
            return wrapper.getPropertyValue(fieldName);
        }

        String camelCase = toCamelCase(fieldName);
        if (!camelCase.equals(fieldName) && wrapper.isReadableProperty(camelCase)) {
            return wrapper.getPropertyValue(camelCase);
        }

        if (source.getData().containsKey(fieldName)) {
            return source.getData().get(fieldName);
        }

        return source.getData().get(camelCase);
    }

    private String toCamelCase(String fieldName) {
        StringBuilder builder = new StringBuilder();
        boolean upperNext = false;
        for (char character : fieldName.toCharArray()) {
            if (character == '_' || character == '-' || character == ' ') {
                upperNext = true;
            } else if (upperNext) {
                builder.append(Character.toUpperCase(character));
                upperNext = false;
            } else {
                builder.append(character);
            }
        }
        return builder.toString();
    }

    private <T> T castValue(Object value, Class<T> targetType) {
        if (value == null || targetType == null) {
            return null;
        }
        if (!targetType.isInstance(value)) {
            return null;
        }
        return targetType.cast(value);
    }

    @Override
    public String toString() {
        return "HookContext{"
                + "event=" + event
                + ", requestId='" + requestId + '\''
                + ", tenantId='" + tenantId + '\''
                + ", userId='" + userId + '\''
                + ", systemMode=" + systemMode
                + ", documentType='" + documentType() + '\''
                + ", documentName='" + documentName() + '\''
                + ", documentId=" + documentId()
                + ", oldDocumentName='" + oldDocumentName() + '\''
                + ", oldDocumentId=" + oldDocumentId()
                + ", sharedKeys=" + sharedState.keySet()
                + '}';
    }
}
