package com.baobab.core.service;

import com.baobab.core.cache.BaobabCacheManager;
import com.baobab.core.cache.BaobabCacheRegion;
import com.baobab.core.cache.CacheScope;
import com.baobab.core.controller.BaobabMethod;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.document.GenericDocument;
import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.exception.BaobabNotFoundException;
import com.baobab.core.exception.BaobabPersistenceException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.hooks.HookContext;
import com.baobab.core.hooks.HookEvent;
import com.baobab.core.hooks.HookManager;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.metrics.BaobabMetrics;
import com.baobab.core.naming.NamingService;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.persistence.DocumentPersistenceAdapter;
import com.baobab.core.persistence.DocumentPersistenceAdapterRegistry;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.registry.DocumentServiceRegistry;
import com.baobab.core.security.TenantContext;
import com.baobab.core.utils.BaobabConstants;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.BeanWrapper;
import org.springframework.beans.PropertyAccessorFactory;
import org.springframework.transaction.annotation.Transactional;

import java.lang.reflect.Method;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Abstract base service for all Baobab documents.
 */
@Slf4j
public abstract class DocumentService<T extends BaobabDocument> {

    protected final BaobabDB baobabDB;
    protected final BResourceRegistry resourceRegistry;

    @Getter
    protected final Class<T> docClass;

    @Autowired
    protected HookManager hookManager;

    @Autowired
    protected DocumentServiceRegistry serviceRegistry;

    @Autowired(required = false)
    protected DocumentPersistenceAdapterRegistry persistenceAdapterRegistry;

    @Autowired(required = false)
    protected BaobabCacheManager documentCacheManager;

    @Autowired(required = false)
    protected BaobabMetrics metrics;

    @Autowired(required = false)
    protected ObjectMapper objectMapper;

    @Autowired(required = false)
    protected NamingService namingService;

    protected DocumentService(BaobabDB baobabDB, BResourceRegistry resourceRegistry, Class<T> docClass) {
        this.baobabDB = baobabDB;
        this.resourceRegistry = resourceRegistry;
        this.docClass = docClass;
    }

    @PostConstruct
    protected void register() {
        if (serviceRegistry != null) {
            serviceRegistry.registerService(docClass, this);
            log.debug("Registered service [{}] for document [{}]", getClass().getSimpleName(), docClass.getSimpleName());
        }
    }

    protected void beforeValidate(T doc) {
    }

    protected void validate(T doc) {
    }

    protected void beforeSave(T doc) {
    }

    protected void afterSave(T doc) {
    }

    protected void beforeDelete(T doc) {
    }

    protected void afterDelete(T doc) {
    }

    @Transactional
    public T save(T doc) {
        return save(resolveDocumentType(doc), doc);
    }

    @Transactional
    protected T save(String documentType, T doc) {
        long startedAt = System.nanoTime();
        doc.setResourceType(documentType);
        BResourceDefinition definition = resourceRegistry.getRequired(documentType);
        prepareForSave(definition, doc);
        T oldDoc = loadExistingDocumentForHooks(definition, documentType, doc);
        HookContext lifecycleContext = buildHookContext(documentType, doc, oldDoc);

        beforeValidate(doc);
        fireHook(documentType, HookEvent.BEFORE_VALIDATE, doc, lifecycleContext);

        validate(doc);

        beforeSave(doc);
        fireHook(documentType, HookEvent.BEFORE_SAVE, doc, lifecycleContext);

        T saved = resolvePersistenceAdapter(doc).save(definition, docClass, doc);
        saved.setResourceType(documentType);
        cacheDocument(definition, documentType, saved);

        afterSave(saved);
        fireHook(documentType, HookEvent.AFTER_SAVE, saved, lifecycleContext);
        recordOperationMetric(BaobabConstants.Metrics.DOCUMENT_SAVE, startedAt, documentType);
        return saved;
    }

    @Transactional
    public T insert(String documentType, T doc) {
        doc.setResourceType(documentType);
        return save(documentType, doc);
    }

    @Transactional
    public void delete(T doc) {
        long startedAt = System.nanoTime();
        String documentType = resolveDocumentType(doc);
        BResourceDefinition definition = resourceRegistry.getRequired(documentType);
        T oldDoc = loadExistingDocumentForHooks(definition, documentType, doc);
        HookContext lifecycleContext = buildHookContext(documentType, doc, oldDoc);

        beforeDelete(doc);
        fireHook(documentType, HookEvent.BEFORE_DELETE, doc, lifecycleContext);

        resolvePersistenceAdapter(doc).delete(definition, docClass, doc.getName());
        evictCachedDocument(definition, documentType, doc);

        afterDelete(doc);
        fireHook(documentType, HookEvent.AFTER_DELETE, doc, lifecycleContext);
        recordOperationMetric(BaobabConstants.Metrics.DOCUMENT_DELETE, startedAt, documentType);
    }

    @Transactional(readOnly = true)
    @SuppressWarnings("unchecked")
    public List<T> getList(String documentType, List<FilterCriterion> filters, int limit, int offset) {
        long startedAt = System.nanoTime();
        if (docClass != BaobabDocument.class && docClass.getSimpleName().equals(documentType)) {
            List<T> results = resolvePersistenceAdapter().getList(
                    resourceRegistry.getRequired(documentType),
                    docClass,
                    filters,
                    limit,
                    offset);
            results.forEach(document -> document.setResourceType(documentType));
            recordOperationMetric(BaobabConstants.Metrics.DOCUMENT_LIST, startedAt, documentType);
            return results;
        }
        if (serviceRegistry != null) {
            var service = serviceRegistry.getServiceByName(documentType);
            if (service.isPresent() && service.get().getDocClass() != BaobabDocument.class) {
                return (List<T>) service.get().getList(documentType, filters, limit, offset);
            }
        }
        BResourceDefinition definition = resourceRegistry.getRequired(documentType);
        List<T> results = (List<T>) resolvePersistenceAdapter().getList(definition, docClass, filters, limit, offset);
        results.forEach(document -> document.setResourceType(documentType));
        recordOperationMetric(BaobabConstants.Metrics.DOCUMENT_LIST, startedAt, documentType);
        return results;
    }

    @Transactional(readOnly = true)
    @SuppressWarnings("unchecked")
    public Optional<T> getDocument(String documentType, String key) {
        long startedAt = System.nanoTime();
        if (docClass != BaobabDocument.class && docClass.getSimpleName().equals(documentType)) {
            BResourceDefinition definition = resourceRegistry.getRequired(documentType);
            Optional<T> cached = getCachedDocument(definition, documentType, key);
            if (cached.isPresent()) {
                recordOperationMetric(BaobabConstants.Metrics.DOCUMENT_GET, startedAt, documentType);
                return cached;
            }
            Optional<T> loaded = loadByNameOrId(definition, documentType, docClass, key);
            recordOperationMetric(BaobabConstants.Metrics.DOCUMENT_GET, startedAt, documentType);
            return loaded;
        }
        if (serviceRegistry != null) {
            var service = serviceRegistry.getServiceByName(documentType);
            if (service.isPresent() && service.get().getDocClass() != BaobabDocument.class) {
                return (Optional<T>) service.get().getDocument(documentType, key);
            }
        }
        BResourceDefinition definition = resourceRegistry.getRequired(documentType);
        Optional<T> cached = getCachedDocument(definition, documentType, key);
        if (cached.isPresent()) {
            recordOperationMetric(BaobabConstants.Metrics.DOCUMENT_GET, startedAt, documentType);
            return cached;
        }
        Optional<T> loaded = loadByNameOrId(definition, documentType, docClass, key);
        recordOperationMetric(BaobabConstants.Metrics.DOCUMENT_GET, startedAt, documentType);
        return loaded;
    }

    @Transactional(readOnly = true)
    public Optional<T> findById(Object id) {
        UUID parsedId = parseUuid(id)
                .orElseThrow(() -> new BaobabValidationException("Document id must be a valid UUID"));
        if (docClass == BaobabDocument.class) {
            throw new BaobabConfigurationException("findById(Object) requires a typed DocumentService");
        }
        String documentType = docClass.getSimpleName();
        BResourceDefinition definition = resourceRegistry.getRequired(documentType);
        Optional<T> loaded = resolvePersistenceAdapter().findById(definition, docClass, parsedId);
        loaded.ifPresent(document -> {
            document.setResourceType(documentType);
            cacheDocument(definition, documentType, document);
        });
        return loaded;
    }

    public Object callWhitelistedMethod(String methodName, T doc, Map<String, Object> args) {
        try {
            Method method = findWhitelistedMethod(methodName);
            return method.invoke(this, doc, args);
        } catch (BaobabNotFoundException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new BaobabPersistenceException("Failed to call whitelisted method: " + methodName, exception);
        }
    }

    private Method findWhitelistedMethod(String methodName) {
        for (Method method : getClass().getMethods()) {
            if (method.getName().equals(methodName) && method.isAnnotationPresent(BaobabMethod.class)) {
                return method;
            }
        }
        throw new BaobabNotFoundException("Whitelisted method", methodName);
    }

    private void fireHook(String docType, HookEvent event, T doc, HookContext lifecycleContext) {
        if (hookManager != null) {
            hookManager.fire(docType, event, doc, lifecycleContext);
        }
    }

    private HookContext buildHookContext(String docType, T doc, T oldDoc) {
        return HookContext.fromTenantContext(
                doc,
                oldDoc,
                HookEvent.BEFORE_VALIDATE,
                Map.of(BaobabConstants.Metadata.DOCUMENT_TYPE, docType));
    }

    private T loadExistingDocumentForHooks(BResourceDefinition definition, String documentType, T doc) {
        if (!shouldLoadOldDocument(definition, documentType, doc)) {
            return null;
        }
        if (doc.getName() != null && !doc.getName().isBlank()) {
            return getDocument(documentType, doc.getName()).orElse(null);
        }
        if (doc.getId() != null) {
            return resolvePersistenceAdapter(doc).findById(definition, docClass, doc.getId()).orElse(null);
        }
        return null;
    }

    protected String persistenceAdapterKey() {
        return null;
    }

    protected boolean shouldLoadOldDocument(BResourceDefinition definition, String docType, T doc) {
        if ((doc.getName() == null || doc.getName().isBlank()) && doc.getId() == null) {
            return false;
        }
        if (definition.trackChanges()) {
            return true;
        }
        return hookManager != null && hookManager.hasSyncHooks(
                docType,
                HookEvent.BEFORE_SAVE,
                HookEvent.AFTER_SAVE,
                HookEvent.BEFORE_DELETE,
                HookEvent.AFTER_DELETE);
    }

    private DocumentPersistenceAdapter resolvePersistenceAdapter() {
        return resolvePersistenceAdapter(null);
    }

    private DocumentPersistenceAdapter resolvePersistenceAdapter(T doc) {
        String adapterKey = doc != null && doc.persistenceAdapterKey() != null && !doc.persistenceAdapterKey().isBlank()
                ? doc.persistenceAdapterKey()
                : persistenceAdapterKey();
        if (persistenceAdapterRegistry != null) {
            Optional<DocumentPersistenceAdapter> adapter = persistenceAdapterRegistry.find(adapterKey);
            if (adapter.isPresent()) {
                return adapter.get();
            }
        }
        return new com.baobab.core.persistence.FrameworkJdbcPersistenceAdapter(baobabDB);
    }

    private Optional<T> getCachedDocument(BResourceDefinition definition, String documentType, String key) {
        if (documentCacheManager == null || objectMapper == null || key == null || key.isBlank()) {
            return Optional.empty();
        }
        BaobabCacheRegion region = documentCacheManager.region(
                BaobabConstants.CacheRegions.DOCUMENTS,
                definition.tenantScoped() ? CacheScope.TENANT : CacheScope.GLOBAL);
        return region.get(documentCacheKey(documentType, key), String.class)
                .map(snapshot -> deserializeCachedDocument(snapshot, cacheDocumentType()))
                .map(document -> {
                    document.setResourceType(documentType);
                    return document;
                });
    }

    private void cacheDocument(BResourceDefinition definition, String documentType, T document) {
        if (documentCacheManager == null || objectMapper == null || document.getName() == null || document.getName().isBlank()) {
            return;
        }
        BaobabCacheRegion region = documentCacheManager.region(
                BaobabConstants.CacheRegions.DOCUMENTS,
                definition.tenantScoped() ? CacheScope.TENANT : CacheScope.GLOBAL);
        try {
            String snapshot = objectMapper.writeValueAsString(document);
            region.put(documentCacheKey(documentType, document.getName()), snapshot, Duration.ofMinutes(5));
            if (document.getId() != null && !document.getId().toString().equals(document.getName())) {
                region.put(documentCacheKey(documentType, document.getId().toString()), snapshot, Duration.ofMinutes(5));
            }
        } catch (JsonProcessingException exception) {
            log.debug("Failed to cache document snapshot for {}: {}", document.getName(), exception.getMessage());
        }
    }

    private void evictCachedDocument(BResourceDefinition definition, String documentType, T document) {
        if (documentCacheManager == null || document.getName() == null || document.getName().isBlank()) {
            return;
        }
        BaobabCacheRegion region = documentCacheManager.region(
                BaobabConstants.CacheRegions.DOCUMENTS,
                definition.tenantScoped() ? CacheScope.TENANT : CacheScope.GLOBAL);
        region.evict(documentCacheKey(documentType, document.getName()));
        if (document.getId() != null && !document.getId().toString().equals(document.getName())) {
            region.evict(documentCacheKey(documentType, document.getId().toString()));
        }
    }

    @SuppressWarnings("unchecked")
    private T deserializeCachedDocument(String snapshot, Class<? extends BaobabDocument> type) {
        try {
            return (T) objectMapper.readValue(snapshot, type);
        } catch (JsonProcessingException exception) {
            throw new BaobabPersistenceException("Failed to deserialize cached document for " + type.getSimpleName(), exception);
        }
    }

    private String documentCacheKey(String documentType, String key) {
        return documentType + ":" + key;
    }

    private void recordOperationMetric(String metricName, long startedAt, String documentType) {
        long elapsedMillis = Duration.ofNanos(System.nanoTime() - startedAt).toMillis();
        if (metrics != null) {
            metrics.recordTimer(metricName, elapsedMillis, Map.of("documentType", documentType));
        }
        if (elapsedMillis > 250) {
            log.warn("Slow document operation [{}] for {} took {} ms", metricName, documentType, elapsedMillis);
        }
    }

    private String resolveDocumentType(T doc) {
        if (docClass != BaobabDocument.class) {
            return docClass.getSimpleName();
        }
        if (doc.getResourceType() != null && !doc.getResourceType().isBlank()) {
            return doc.getResourceType();
        }
        Object hintedType = doc.getData().get(BaobabConstants.Metadata.DOCUMENT_TYPE);
        if (hintedType instanceof String value && !value.isBlank()) {
            doc.setResourceType(value);
            return value;
        }
        throw new BaobabConfigurationException("Document type is required for generic document operations");
    }

    private void prepareForSave(BResourceDefinition definition, T doc) {
        Instant now = Instant.now();
        if (doc.getId() == null) {
            doc.setId(UUID.randomUUID());
        }
        if (doc.getName() == null || doc.getName().isBlank()) {
            doc.setName(resolveDocumentName(definition, doc));
        }
        if (definition.tenantScoped() && (doc.getTenantId() == null || doc.getTenantId().isBlank())) {
            doc.setTenantId(TenantContext.requireTenantId());
        }
        if (doc.getOwner() == null || doc.getOwner().isBlank()) {
            doc.setOwner(TenantContext.current().map(execution -> execution.userId()).orElse(null));
        }
        if (doc.getCreatedBy() == null || doc.getCreatedBy().isBlank()) {
            doc.setCreatedBy(TenantContext.current().map(execution -> execution.userId()).orElse(null));
        }
        doc.setModifiedBy(TenantContext.current().map(execution -> execution.userId()).orElse(null));
        if (doc.getCreatedAt() == null) {
            doc.setCreatedAt(now);
        }
        doc.setModifiedAt(now);
        if (doc.getDocstatus() == null) {
            doc.setDocstatus(BaobabConstants.DOCSTATUS_DRAFT);
        }
    }

    private String resolveDocumentName(BResourceDefinition definition, T doc) {
        String autoname = definition.autoname();
        if (autoname == null || autoname.isBlank() || "UUID".equalsIgnoreCase(autoname)) {
            return doc.getId().toString();
        }
        if (autoname.startsWith("field:")) {
            String fieldname = autoname.substring("field:".length()).trim();
            Object value = readDocumentFieldValue(doc, fieldname);
            if (value == null || value.toString().isBlank()) {
                throw new BaobabValidationException("Document name field is blank: " + fieldname);
            }
            return value.toString();
        }
        if ("autoincrement".equalsIgnoreCase(autoname)) {
            if (namingService == null) {
                return doc.getId().toString();
            }
            BResourceDefinition synthetic = new BResourceDefinition(
                    definition.resourceName(),
                    definition.resourceLabel(),
                    definition.module(),
                    definition.tableName(),
                    definition.tenantScoped(),
                    "{#####}",
                    definition.trackChanges(),
                    definition.fields());
            return namingService.nextName(synthetic, tenantIdForNaming(definition, doc));
        }
        if (namingService != null && namingService.hasPattern(definition)) {
            return namingService.nextName(definition, tenantIdForNaming(definition, doc));
        }
        return doc.getId().toString();
    }

    private String tenantIdForNaming(BResourceDefinition definition, T doc) {
        if (!definition.tenantScoped()) {
            return null;
        }
        return doc.getTenantId() != null && !doc.getTenantId().isBlank()
                ? doc.getTenantId()
                : TenantContext.requireTenantId();
    }

    private Optional<T> loadByNameOrId(BResourceDefinition definition, String documentType, Class<T> type, String key) {
        Optional<T> loaded = resolvePersistenceAdapter().getDocument(definition, type, key);
        if (loaded.isEmpty()) {
            Optional<UUID> parsedId = parseUuid(key);
            if (parsedId.isPresent()) {
                loaded = resolvePersistenceAdapter().findById(definition, type, parsedId.get());
            }
        }
        loaded.ifPresent(document -> {
            document.setResourceType(documentType);
            cacheDocument(definition, documentType, document);
        });
        return loaded;
    }

    private Optional<UUID> parseUuid(Object value) {
        if (value == null) {
            return Optional.empty();
        }
        if (value instanceof UUID uuid) {
            return Optional.of(uuid);
        }
        try {
            return Optional.of(UUID.fromString(value.toString()));
        } catch (IllegalArgumentException exception) {
            return Optional.empty();
        }
    }

    private Class<? extends BaobabDocument> cacheDocumentType() {
        return docClass == BaobabDocument.class ? GenericDocument.class : docClass;
    }

    private Object readDocumentFieldValue(T doc, String fieldname) {
        BeanWrapper wrapper = PropertyAccessorFactory.forBeanPropertyAccess(doc);
        String propertyName = toCamelCase(fieldname);
        if (wrapper.isReadableProperty(propertyName)) {
            return wrapper.getPropertyValue(propertyName);
        }
        return doc.getData().get(fieldname);
    }

    private String toCamelCase(String value) {
        StringBuilder builder = new StringBuilder();
        boolean capitalizeNext = false;
        for (int index = 0; index < value.length(); index++) {
            char current = value.charAt(index);
            if (current == '_') {
                capitalizeNext = true;
                continue;
            }
            if (builder.isEmpty()) {
                builder.append(Character.toLowerCase(current));
            } else if (capitalizeNext) {
                builder.append(Character.toUpperCase(current));
                capitalizeNext = false;
            } else {
                builder.append(current);
            }
        }
        return builder.toString();
    }
}
