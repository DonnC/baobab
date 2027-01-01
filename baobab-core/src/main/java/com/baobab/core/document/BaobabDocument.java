package com.baobab.core.document;

import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.registry.DocumentServiceProvider;
import com.baobab.core.service.DocumentService;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.core.utils.BaobabFieldValues;
import com.baobab.core.utils.BaobabJsonUtils;
import com.baobab.core.utils.BaobabTextUtils;
import com.fasterxml.jackson.annotation.JsonIgnore;
import java.util.Set;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.BeanWrapper;
import org.springframework.beans.PropertyAccessorFactory;

/**
 * Base document for all Baobab resources.
 * Provides ergonomic instance helpers like save() and insert().
 */
@Getter
@Setter
@ToString
@NoArgsConstructor
public abstract class BaobabDocument implements Document {

    private UUID id;
    private String name;
    private String tenantId;
    private String owner;
    private String createdBy;
    private Instant createdAt;
    private String modifiedBy;
    private Instant modifiedAt;
    private Long version = 0L;
    private Integer docstatus = 0;

    // Field values stay out of toString, so logging a record never writes its data, Secret values included.
    @ToString.Exclude
    private final Map<String, Object> additionalData = new LinkedHashMap<>();
    @ToString.Exclude
    private final List<PendingRelatedDocument> pendingRelatedDocuments = new ArrayList<>();

    /** Whether this final document is a draft: still editable, not yet submitted. Records of other types are always drafts. */
    @JsonIgnore
    public boolean isDraft() {
        return docstatus == null || docstatus == BaobabConstants.DOCSTATUS_DRAFT;
    }

    /** Whether this final document is submitted: only its fields kept editable after submit can change. */
    @JsonIgnore
    public boolean isSubmitted() {
        return docstatus != null && docstatus == BaobabConstants.DOCSTATUS_SUBMITTED;
    }

    /** Whether this final document is cancelled: it no longer changes and new links cannot point at it. */
    @JsonIgnore
    public boolean isCancelled() {
        return docstatus != null && docstatus == BaobabConstants.DOCSTATUS_CANCELLED;
    }

    @JsonIgnore
    protected transient DocumentService<? extends BaobabDocument> service;

    @JsonIgnore
    private transient String resourceType;

    /** Fields the caller sent empty on purpose, so a save does not fill them from a linked record. */
    @JsonIgnore
    @ToString.Exclude
    private transient Set<String> leftEmpty = Set.of();

    @Override
    public Map<String, Object> getData() {
        return additionalData;
    }

    @Override
    public void setData(Map<String, Object> values) {
        additionalData.clear();
        if (values != null) {
            additionalData.putAll(values);
        }
    }

    protected void putDataValue(String fieldname, Object value) {
        if (value == null) {
            additionalData.remove(fieldname);
            return;
        }
        additionalData.put(fieldname, value);
    }

    /**
     * Sets a field's value by fieldname: the Java property when the class has one, otherwise the data map. The value is
     * kept as given; a save converts it to the field's type and checks it.
     */
    public void setFieldValue(String fieldname, Object value) {
        BeanWrapper wrapper =
                PropertyAccessorFactory.forBeanPropertyAccess(this);
        String propertyName = BaobabTextUtils.toCamelCase(fieldname);
        if (wrapper.isWritableProperty(propertyName)) {
            wrapper.setPropertyValue(propertyName, value);
            return;
        }
        putDataValue(fieldname, value);
    }

    /** A field's value by fieldname: the Java property when it holds one, otherwise the data map. */
    public Object fieldValue(String fieldname) {
        BeanWrapper wrapper =
                PropertyAccessorFactory.forBeanPropertyAccess(this);
        String propertyName = BaobabTextUtils.toCamelCase(fieldname);
        if (wrapper.isReadableProperty(propertyName)) {
            Object propertyValue = wrapper.getPropertyValue(propertyName);
            if (propertyValue != null) {
                return propertyValue;
            }
        }
        return getData().get(fieldname);
    }

    /**
     * A field's value by fieldname, as {@code type}: found like {@link #fieldValue(String)} (the Java property, then the
     * data map) and converted the way request JSON is, so {@code fieldValue("balance", BigDecimal.class)} works whether
     * the field is a real column or extra data. Null when the field is empty.
     *
     * @throws com.baobab.core.exception.BaobabValidationException when the value cannot become {@code type}
     */
    public <T> T fieldValue(String fieldname, Class<T> type) {
        Object value = fieldValue(fieldname);
        try {
            return BaobabJsonUtils.convert(value, type);
        } catch (IllegalArgumentException wrong) {
            throw new BaobabValidationException(
                    "The field " + fieldname + " cannot be read as a " + type.getSimpleName() + ".");
        }
    }

    @SuppressWarnings("unchecked")
    protected <T> T readDataValue(String fieldname, Class<T> valueType) {
        Object value = additionalData.get(fieldname);
        if (value == null) {
            return null;
        }
        if (valueType.isInstance(value)) {
            return (T) value;
        }
        if (valueType == String.class) {
            return (T) value.toString();
        }
        if (valueType == Integer.class) {
            return (T) Integer.valueOf(value.toString());
        }
        if (valueType == Long.class) {
            return (T) Long.valueOf(value.toString());
        }
        if (valueType == Boolean.class) {
            return (T) Boolean.valueOf(value.toString());
        }
        throw new BaobabConfigurationException(
                "Unsupported data value conversion for field " + fieldname + " to " + valueType.getName());
    }

    protected BigDecimal readBigDecimalDataValue(String fieldname) {
        Object value = additionalData.get(fieldname);
        if (value == null) {
            return null;
        }
        if (value instanceof BigDecimal decimal) {
            return decimal;
        }
        if (value instanceof Integer integer) {
            return BigDecimal.valueOf(integer.longValue());
        }
        if (value instanceof Long longValue) {
            return BigDecimal.valueOf(longValue);
        }
        if (value instanceof Double doubleValue) {
            return BigDecimal.valueOf(doubleValue);
        }
        if (value instanceof Float floatValue) {
            return BigDecimal.valueOf(floatValue.doubleValue());
        }
        return new BigDecimal(value.toString());
    }

    /** A MultiSelect value as a list; a list, a JSON list or comma/new-line text all read the same. */
    protected List<String> readStringListDataValue(String fieldname) {
        Object value = additionalData.get(fieldname);
        return value == null ? null : BaobabFieldValues.stringList(value);
    }

    protected LocalDate readLocalDateDataValue(String fieldname) {
        Object value = additionalData.get(fieldname);
        if (value == null) {
            return null;
        }
        if (value instanceof LocalDate localDate) {
            return localDate;
        }
        return LocalDate.parse(value.toString());
    }

    protected LocalDateTime readLocalDateTimeDataValue(String fieldname) {
        Object value = additionalData.get(fieldname);
        if (value == null) {
            return null;
        }
        if (value instanceof LocalDateTime localDateTime) {
            return localDateTime;
        }
        return LocalDateTime.parse(value.toString());
    }

    @SuppressWarnings("unchecked")
    protected Map<String, Object> readMapDataValue(String fieldname) {
        Object value = additionalData.get(fieldname);
        if (value == null) {
            return null;
        }
        if (value instanceof Map<?, ?> mapValue) {
            Map<String, Object> normalized = new LinkedHashMap<>();
            mapValue.forEach((key, entryValue) -> normalized.put(String.valueOf(key), entryValue));
            return normalized;
        }
        throw new BaobabConfigurationException(
                "Unsupported data value conversion for field " + fieldname + " to java.util.Map");
    }

    public List<PendingRelatedDocument> getPendingRelatedDocuments() {
        return List.copyOf(pendingRelatedDocuments);
    }

    public void clearPendingRelatedDocuments() {
        pendingRelatedDocuments.clear();
    }

    @SuppressWarnings("unchecked")
    public <D extends BaobabDocument> D addComment(String commentType, String content, String author) {
        GenericDocument comment = new GenericDocument();
        comment.setId(UUID.randomUUID());
        comment.setName(UUID.randomUUID().toString());
        comment.getData().put(BaobabConstants.CommentFields.TYPE, commentType);
        comment.getData().put(BaobabConstants.CommentFields.AUTHOR, author);
        comment.getData().put(BaobabConstants.CommentFields.CONTENT, content);
        queueRelatedDocument(
                BaobabConstants.Resources.COMMENT,
                comment,
                BaobabConstants.CommentFields.REFERENCE_TYPE,
                BaobabConstants.CommentFields.REFERENCE_ID);
        return (D) this;
    }

    @SuppressWarnings("unchecked")
    public <D extends BaobabDocument> D attachFile(String fileName, String fileUrl, boolean isPrivate) {
        GenericDocument file = new GenericDocument();
        file.setId(UUID.randomUUID());
        file.setName(UUID.randomUUID().toString());
        file.getData().put(BaobabConstants.FileFields.FILE_NAME, fileName);
        file.getData().put(BaobabConstants.FileFields.FILE_URL, fileUrl);
        file.getData().put(BaobabConstants.FileFields.IS_PRIVATE, isPrivate);
        queueRelatedDocument(
                BaobabConstants.Resources.FILE,
                file,
                BaobabConstants.FileFields.ATTACHED_TO_TYPE,
                BaobabConstants.FileFields.ATTACHED_TO_ID);
        return (D) this;
    }

    @SuppressWarnings("unchecked")
    public <D extends BaobabDocument> D recordWorkflowAction(
            String action,
            String currentState,
            String nextState,
            String completedBy) {
        GenericDocument workflowAction = new GenericDocument();
        workflowAction.setId(UUID.randomUUID());
        workflowAction.setName(UUID.randomUUID().toString());
        workflowAction.getData().put(BaobabConstants.WorkflowActionFields.ACTION, action);
        workflowAction.getData().put(BaobabConstants.WorkflowActionFields.CURRENT_STATE, currentState);
        workflowAction.getData().put(BaobabConstants.WorkflowActionFields.NEXT_STATE, nextState);
        workflowAction.getData().put(BaobabConstants.WorkflowActionFields.COMPLETED_BY, completedBy);
        queueRelatedDocument(
                BaobabConstants.Resources.WORKFLOW_ACTION,
                workflowAction,
                BaobabConstants.WorkflowActionFields.REFERENCE_TYPE,
                BaobabConstants.WorkflowActionFields.REFERENCE_ID);
        return (D) this;
    }

    public void queueRelatedDocument(
            String resourceName,
            BaobabDocument relatedDocument,
            String parentDocumentTypeField,
            String parentIdField) {
        pendingRelatedDocuments.add(new PendingRelatedDocument(
                resourceName,
                relatedDocument,
                parentDocumentTypeField,
                parentIdField));
    }

    @JsonIgnore
    public String persistenceAdapterKey() {
        return null;
    }

    // Ergonomic Instance Helpers

    @SuppressWarnings("unchecked")
    protected <D extends BaobabDocument> DocumentService<D> ensureServiceAttached() {
        if (this.service != null) {
            return (DocumentService<D>) this.service;
        }
        var registry = DocumentServiceProvider.registry();
        var svcOpt = registry.getService((Class<D>) this.getClass());
        if (svcOpt.isPresent()) {
            this.service = svcOpt.get();
            return (DocumentService<D>) this.service;
        }

        // Try fallback by name
        var svcByName = registry.getServiceByName(this.getClass().getSimpleName());
        if (svcByName.isPresent()) {
            this.service = svcByName.get();
            return (DocumentService<D>) this.service;
        }

        throw new BaobabConfigurationException("No DocumentService registered for " + this.getClass().getSimpleName());
    }

    @SuppressWarnings("unchecked")
    public <D extends BaobabDocument> D save() {
        DocumentService<D> svc = ensureServiceAttached();
        return svc.save((D) this);
    }

    @SuppressWarnings("unchecked")
    public <D extends BaobabDocument> D insert() {
        // For insert, we expect ID to be null or handled by service
        DocumentService<D> svc = ensureServiceAttached();
        return svc.save((D) this);
    }

    @SuppressWarnings("unchecked")
    public <D extends BaobabDocument> void deleteDoc() {
        DocumentService<D> svc = ensureServiceAttached();
        svc.delete((D) this);
    }
}
