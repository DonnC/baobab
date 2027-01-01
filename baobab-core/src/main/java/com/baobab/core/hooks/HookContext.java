package com.baobab.core.hooks;

import com.baobab.core.Baobab;
import com.baobab.core.audit.AuditExecutionContext;
import com.baobab.core.audit.BaobabReference;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.utils.BaobabJsonUtils;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.document.Stage;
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
import java.util.function.Predicate;

/**
 * Execution metadata and lifecycle state passed to document hooks.
 */
@NullMarked
public final class HookContext {

    private final @Nullable String tenantId;
    private final @Nullable String userId;
    private final Set<String> roles;
    private final String requestId;
    private final boolean systemMode;
    private final @Nullable BaobabDocument document;
    private final @Nullable BaobabDocument oldDocument;
    private final @Nullable HookEvent event;
    private final Map<String, Object> metadata;
    private final Map<String, Object> sharedState;

    private HookContext(
            @Nullable String tenantId,
            @Nullable String userId,
            @Nullable Set<String> roles,
            @Nullable String requestId,
            boolean systemMode,
            @Nullable BaobabDocument document,
            @Nullable BaobabDocument oldDocument,
            @Nullable HookEvent event,
            @Nullable Map<String, Object> metadata,
            @Nullable Map<String, Object> sharedState) {
        this.tenantId = tenantId;
        this.userId = userId;
        this.roles = roles == null ? Set.of() : Set.copyOf(roles);
        this.requestId = requestId == null || requestId.isBlank() ? BaobabReference.next() : requestId;
        this.systemMode = systemMode;
        this.document = document;
        this.oldDocument = oldDocument;
        this.event = event;
        this.metadata = metadata == null ? Map.of() : Map.copyOf(new LinkedHashMap<>(metadata));
        this.sharedState = sharedState == null ? new ConcurrentHashMap<>() : sharedState;
    }

    public static HookContext fromTenantContext(
            @Nullable BaobabDocument document,
            @Nullable BaobabDocument oldDocument,
            @Nullable HookEvent event,
            @Nullable Map<String, Object> metadata) {
        TenantExecution execution = TenantContext.current()
                .orElseGet(() -> new TenantExecution(null, null, Set.of(), true));
        return new HookContext(
                execution.tenantId(),
                execution.userId(),
                execution.roles(),
                AuditExecutionContext.current().map(state -> state.requestId).orElse(null),
                execution.systemMode(),
                document,
                oldDocument,
                event,
                metadata,
                new ConcurrentHashMap<>());
    }

    public static HookContext fromTenantContext(@Nullable Map<String, Object> metadata) {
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

    public @Nullable String tenantId() {
        return tenantId;
    }

    public @Nullable String userId() {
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

    public @Nullable HookEvent event() {
        return event;
    }

    public @Nullable BaobabDocument document() {
        return document;
    }

    public @Nullable BaobabDocument oldDocument() {
        return oldDocument;
    }

    public Map<String, Object> metadata() {
        return metadata;
    }

    public Map<String, Object> sharedState() {
        return sharedState;
    }

    public @Nullable String documentType() {
        if (document == null) {
            Object metadataType = metadata.get("documentType");
            return metadataType == null ? null : metadataType.toString();
        }
        if (document.getResourceType() != null && !document.getResourceType().isBlank()) {
            return document.getResourceType();
        }
        return document.getClass().getSimpleName();
    }

    public @Nullable UUID documentId() {
        return document == null ? null : document.getId();
    }

    public @Nullable String documentName() {
        return document == null ? null : document.getName();
    }

    public @Nullable UUID oldDocumentId() {
        return oldDocument == null ? null : oldDocument.getId();
    }

    public @Nullable String oldDocumentName() {
        return oldDocument == null ? null : oldDocument.getName();
    }

    @SuppressWarnings("unchecked")
    public <T extends BaobabDocument> @Nullable T doc(Class<T> type) {
        if (document == null) {
            return null;
        }
        return type.cast(document);
    }

    @SuppressWarnings("unchecked")
    public <T extends BaobabDocument> @Nullable T oldDoc(Class<T> type) {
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

    /**
     * Whether this save moved the record into a stage: true when the record is there now and was not before (or is new).
     * Use it to act once, on the save that got there:
     * {@code if (context.became(Stage::isApproved)) openAccount(request);}
     */
    public boolean became(Predicate<Stage> stage) {
        if (document == null || !stage.test(Baobab.stage(document))) return false;
        return oldDocument == null || !stage.test(Baobab.stage(oldDocument));
    }

    /** The saved record's field as {@code targetType}, converted like {@link BaobabDocument#fieldValue(String, Class)}. */
    public <T> @Nullable T value(String fieldName, Class<T> targetType) {
        return convert(readFieldValue(document, fieldName), fieldName, targetType);
    }

    /** The field's value before this save, as {@code targetType}; null for a new record. */
    public <T> @Nullable T oldValue(String fieldName, Class<T> targetType) {
        return convert(readFieldValue(oldDocument, fieldName), fieldName, targetType);
    }

    private static <T> @Nullable T convert(@Nullable Object value, String fieldName, Class<T> targetType) {
        if (value == null || targetType == null) return null;
        try {
            return BaobabJsonUtils.convert(value, targetType);
        } catch (IllegalArgumentException wrong) {
            throw new BaobabValidationException(
                    "The field " + fieldName + " cannot be read as a " + targetType.getSimpleName() + ".");
        }
    }

    private @Nullable Object readFieldValue(@Nullable BaobabDocument source, String fieldName) {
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
