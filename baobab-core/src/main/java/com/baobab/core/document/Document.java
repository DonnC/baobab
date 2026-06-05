package com.baobab.core.document;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * Canonical runtime contract for Baobab documents.
 */
public interface Document {

    UUID getId();

    void setId(UUID id);

    String getName();

    void setName(String name);

    String getTenantId();

    void setTenantId(String tenantId);

    String getOwner();

    void setOwner(String owner);

    String getCreatedBy();

    void setCreatedBy(String createdBy);

    Instant getCreatedAt();

    void setCreatedAt(Instant createdAt);

    String getModifiedBy();

    void setModifiedBy(String modifiedBy);

    Instant getModifiedAt();

    void setModifiedAt(Instant modifiedAt);

    Long getVersion();

    void setVersion(Long version);

    Integer getDocstatus();

    void setDocstatus(Integer docstatus);

    Map<String, Object> getData();

    void setData(Map<String, Object> values);

    default Object getValue(String key) {
        return getData().get(key);
    }

    default void setValue(String key, Object value) {
        getData().put(key, value);
    }

    default void syncTypedFieldsFromData() {
    }

    default void syncDataFromTypedFields() {
    }
}
