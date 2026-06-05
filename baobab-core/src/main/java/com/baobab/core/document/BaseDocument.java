package com.baobab.core.document;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Framework-owned base implementation for all Baobab documents.
 */
@Getter
@Setter
@ToString
@NoArgsConstructor
public abstract class BaseDocument implements Document {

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

    // Threaded comments
    private List<DocumentComment> comments = new ArrayList<>();

    private final Map<String, Object> additionalData = new LinkedHashMap<>();

    @Override
    public Map<String, Object> getData() {
        return additionalData;
    }

    @Override
    public void setData(Map<String, Object> values) {
        setAdditionalData(values);
    }

    // Explicit implementations for Document interface to assist some toolchains
    @Override
    public String getCreatedBy() {
        return createdBy;
    }

    @Override
    public void setCreatedBy(String createdBy) {
        this.createdBy = createdBy;
    }

    @Override
    public String getModifiedBy() {
        return modifiedBy;
    }

    @Override
    public void setModifiedBy(String modifiedBy) {
        this.modifiedBy = modifiedBy;
    }

    @Override
    public Long getVersion() {
        return version;
    }

    @Override
    public void setVersion(Long version) {
        this.version = version;
    }

    public Object getDynamicValue(String key) {
        return additionalData.get(key);
    }

    public void setDynamicValue(String key, Object value) {
        Objects.requireNonNull(key, "key must not be null");
        additionalData.put(key, value);
    }

    public void setAdditionalData(Map<String, Object> values) {
        additionalData.clear();
        if (values != null) {
            additionalData.putAll(values);
        }
    }

    protected String stringValue(String key) {
        Object value = additionalData.get(key);
        return value == null ? null : value.toString();
    }

    protected LocalDate localDateValue(String key) {
        Object value = additionalData.get(key);
        if (value == null) {
            return null;
        }
        if (value instanceof LocalDate localDate) {
            return localDate;
        }
        return LocalDate.parse(value.toString());
    }

    public void syncDataFromTypedFields() {
        // To be overridden by generated subclasses
    }

    public void syncTypedFieldsFromData() {
        // To be overridden by generated subclasses
    }

    protected void putIfNotNull(String key, Object value) {
        if (value != null) {
            additionalData.put(key, value);
        }
    }
}
