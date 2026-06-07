package com.baobab.core.document;

import com.baobab.core.registry.DocumentServiceProvider;
import com.baobab.core.service.DocumentService;
import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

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

    private final Map<String, Object> additionalData = new LinkedHashMap<>();

    @JsonIgnore
    protected transient DocumentService<? extends BaobabDocument> service;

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

        throw new IllegalStateException("No DocumentService registered for " + this.getClass().getSimpleName());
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

    public void syncDataFromTypedFields() {
        // To be overridden by generated subclasses
    }

    public void syncTypedFieldsFromData() {
        // To be overridden by generated subclasses
    }
}
