package com.baobab.core.service;

import com.baobab.core.cache.BaobabCacheManager;
import com.baobab.core.cache.BaobabCacheRegion;
import com.baobab.core.cache.CacheScope;
import com.baobab.core.controller.BaobabMethod;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.hooks.HookContext;
import com.baobab.core.hooks.HookEvent;
import com.baobab.core.hooks.HookManager;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.metrics.BaobabMetrics;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.persistence.DocumentPersistenceAdapter;
import com.baobab.core.persistence.DocumentPersistenceAdapterRegistry;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.registry.DocumentServiceRegistry;
import com.baobab.core.utils.BaobabConstants;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Abstract base service for all Baobab documents.
 *
 * <p>
 * Provides CRUD operations, the full pre/post lifecycle hook sequence,
 * and self-registration into {@link DocumentServiceRegistry} on startup.
 * All developer-defined service classes extend this base and override only the
 * hooks they care about.
 * </p>
 *
 * <p>
 * {@link HookManager} and {@link DocumentServiceRegistry} are injected by
 * Spring
 * after construction via {@code @Autowired}. In tests or offline contexts where
 * Spring is absent you can set them directly via the protected setters.
 * </p>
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

    // ─────────────────────────────────────────────────────────────────────────
    // Constructor
    // ─────────────────────────────────────────────────────────────────────────

    protected DocumentService(BaobabDB baobabDB, BResourceRegistry resourceRegistry, Class<T> docClass) {
        this.baobabDB = baobabDB;
        this.resourceRegistry = resourceRegistry;
        this.docClass = docClass;
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Self-registration (Spring-managed beans only)
    // ─────────────────────────────────────────────────────────────────────────

    @PostConstruct
    protected void register() {
        if (serviceRegistry != null) {
            serviceRegistry.registerService(docClass, this);
            log.debug("Registered service [{}] for document [{}]",
                    getClass().getSimpleName(), docClass.getSimpleName());
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Lifecycle hook overrides — no-ops by default, override as needed
    // ─────────────────────────────────────────────────────────────────────────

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

    // ─────────────────────────────────────────────────────────────────────────
    // CRUD
    // ─────────────────────────────────────────────────────────────────────────

    @Transactional
    @SuppressWarnings("unchecked")
    public T save(T doc) {
        long startedAt = System.nanoTime();
        String docType = docClass.getSimpleName();
        BResourceDefinition definition = resourceRegistry.getRequired(docType);
        T oldDoc = loadExistingDocumentForHooks(definition, docType, doc);
        HookContext lifecycleContext = buildHookContext(docType, doc, oldDoc);

        beforeValidate(doc);
        fireHook(docType, HookEvent.BEFORE_VALIDATE, doc, lifecycleContext);

        validate(doc);

        beforeSave(doc);
        fireHook(docType, HookEvent.BEFORE_SAVE, doc, lifecycleContext);

        T saved = resolvePersistenceAdapter(doc).save(definition, docClass, doc);
        cacheDocument(definition, docType, saved);

        afterSave(saved);
        fireHook(docType, HookEvent.AFTER_SAVE, saved, lifecycleContext);
        recordOperationMetric(BaobabConstants.Metrics.DOCUMENT_SAVE, startedAt, docType);

        return saved;
    }

    @Transactional
    public T insert(String documentType, T doc) {
        return save(doc);
    }

    @Transactional
    public void delete(T doc) {
        long startedAt = System.nanoTime();
        String docType = docClass.getSimpleName();
        BResourceDefinition definition = resourceRegistry.getRequired(docType);
        T oldDoc = loadExistingDocumentForHooks(definition, docType, doc);
        HookContext lifecycleContext = buildHookContext(docType, doc, oldDoc);
        beforeDelete(doc);
        fireHook(docType, HookEvent.BEFORE_DELETE, doc, lifecycleContext);

        resolvePersistenceAdapter().delete(definition, docClass, doc.getName());
        evictCachedDocument(definition, docType, doc.getName());

        afterDelete(doc);
        fireHook(docType, HookEvent.AFTER_DELETE, doc, lifecycleContext);
        recordOperationMetric(BaobabConstants.Metrics.DOCUMENT_DELETE, startedAt, docType);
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
        recordOperationMetric(BaobabConstants.Metrics.DOCUMENT_LIST, startedAt, documentType);
        return results;
    }

    @Transactional(readOnly = true)
    @SuppressWarnings("unchecked")
    public Optional<T> getDocument(String documentType, String name) {
        long startedAt = System.nanoTime();
        if (docClass != BaobabDocument.class && docClass.getSimpleName().equals(documentType)) {
            BResourceDefinition definition = resourceRegistry.getRequired(documentType);
            Optional<T> cached = getCachedDocument(definition, documentType, name);
            if (cached.isPresent()) {
                recordOperationMetric(BaobabConstants.Metrics.DOCUMENT_GET, startedAt, documentType);
                return cached;
            }
            Optional<T> loaded = resolvePersistenceAdapter().getDocument(definition, docClass, name);
            loaded.ifPresent(document -> cacheDocument(definition, documentType, document));
            recordOperationMetric(BaobabConstants.Metrics.DOCUMENT_GET, startedAt, documentType);
            return loaded;
        }
        if (serviceRegistry != null) {
            var service = serviceRegistry.getServiceByName(documentType);
            if (service.isPresent() && service.get().getDocClass() != BaobabDocument.class) {
                return (Optional<T>) service.get().getDocument(documentType, name);
            }
        }
        BResourceDefinition definition = resourceRegistry.getRequired(documentType);
        Optional<T> cached = getCachedDocument(definition, documentType, name);
        if (cached.isPresent()) {
            recordOperationMetric(BaobabConstants.Metrics.DOCUMENT_GET, startedAt, documentType);
            return cached;
        }
        Optional<T> loaded = (Optional<T>) resolvePersistenceAdapter().getDocument(definition, docClass, name);
        loaded.ifPresent(document -> cacheDocument(definition, documentType, document));
        recordOperationMetric(BaobabConstants.Metrics.DOCUMENT_GET, startedAt, documentType);
        return loaded;
    }

    @Transactional(readOnly = true)
    public Optional<T> findById(Object id) {
        // Placeholder — extend if keyed lookup by UUID is needed
        return Optional.empty();
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Whitelisted method dispatch (used by controller for frontend calls)
    // ─────────────────────────────────────────────────────────────────────────

    public Object callWhitelistedMethod(String methodName, T doc, Map<String, Object> args) {
        try {
            Method method = findWhitelistedMethod(methodName);
            return method.invoke(this, doc, args);
        } catch (Exception e) {
            throw new RuntimeException("Failed to call whitelisted method: " + methodName, e);
        }
    }

    private Method findWhitelistedMethod(String methodName) throws NoSuchMethodException {
        for (Method m : getClass().getMethods()) {
            if (m.getName().equals(methodName) && m.isAnnotationPresent(BaobabMethod.class)) {
                return m;
            }
        }
        throw new NoSuchMethodException(methodName);
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Internal helpers
    // ─────────────────────────────────────────────────────────────────────────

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

    private T loadExistingDocumentForHooks(BResourceDefinition definition, String docType, T doc) {
        if (!shouldLoadOldDocument(definition, docType, doc)) {
            return null;
        }
        return getDocument(docType, doc.getName()).orElse(null);
    }

    protected String persistenceAdapterKey() {
        return null;
    }

    protected boolean shouldLoadOldDocument(BResourceDefinition definition, String docType, T doc) {
        if (doc.getName() == null || doc.getName().isBlank()) {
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

    private Optional<T> getCachedDocument(BResourceDefinition definition, String documentType, String name) {
        if (documentCacheManager == null || objectMapper == null || name == null || name.isBlank()) {
            return Optional.empty();
        }
        BaobabCacheRegion region = documentCacheManager.region(
                BaobabConstants.CacheRegions.DOCUMENTS,
                definition.tenantScoped() ? CacheScope.TENANT : CacheScope.GLOBAL);
        return region.get(documentCacheKey(documentType, name), String.class)
                .map(snapshot -> deserializeCachedDocument(snapshot, docClass));
    }

    private void cacheDocument(BResourceDefinition definition, String documentType, T document) {
        if (documentCacheManager == null || objectMapper == null || document.getName() == null || document.getName().isBlank()) {
            return;
        }
        BaobabCacheRegion region = documentCacheManager.region(
                BaobabConstants.CacheRegions.DOCUMENTS,
                definition.tenantScoped() ? CacheScope.TENANT : CacheScope.GLOBAL);
        try {
            region.put(documentCacheKey(documentType, document.getName()), objectMapper.writeValueAsString(document), Duration.ofMinutes(5));
        } catch (JsonProcessingException exception) {
            log.debug("Failed to cache document snapshot for {}: {}", document.getName(), exception.getMessage());
        }
    }

    private void evictCachedDocument(BResourceDefinition definition, String documentType, String name) {
        if (documentCacheManager == null || name == null || name.isBlank()) {
            return;
        }
        documentCacheManager.region(
                BaobabConstants.CacheRegions.DOCUMENTS,
                definition.tenantScoped() ? CacheScope.TENANT : CacheScope.GLOBAL)
                .evict(documentCacheKey(documentType, name));
    }

    private T deserializeCachedDocument(String snapshot, Class<T> type) {
        try {
            return objectMapper.readValue(snapshot, type);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Failed to deserialize cached document for " + type.getSimpleName(), exception);
        }
    }

    private String documentCacheKey(String documentType, String name) {
        return documentType + ":" + name;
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
}
