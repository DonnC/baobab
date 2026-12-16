package com.baobab.core.service;

import com.baobab.core.cache.BaobabCacheManager;
import com.baobab.core.cache.BaobabCacheRegion;
import com.baobab.core.cache.CacheScope;
import com.baobab.core.controller.BaobabMethod;
import com.baobab.core.security.BaobabDocumentPermission;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.document.GenericDocument;
import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.exception.BaobabNotFoundException;
import com.baobab.core.exception.BaobabPersistenceException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.hooks.HookContext;
import com.baobab.core.hooks.HookEvent;
import com.baobab.core.hooks.HookManager;
import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.metadata.FieldStorage;
import com.baobab.core.metrics.BaobabMetrics;
import com.baobab.core.naming.NamingService;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.persistence.DocumentPersistenceAdapter;
import com.baobab.core.persistence.DocumentPersistenceAdapterRegistry;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.registry.DocumentServiceRegistry;
import com.baobab.core.security.TenantContext;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.core.utils.CommittedEffects;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import com.baobab.core.utils.BaobabUuidUtils;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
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
import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static com.baobab.core.utils.BaobabTextUtils.toCamelCase;

/**
 * Abstract base service for all Baobab documents.
 */
@Slf4j
public abstract class DocumentService<T extends BaobabDocument> {

    protected final BaobabDB baobabDB;
    protected final BResourceRegistry resourceRegistry;
    private final DocumentPersistenceAdapter defaultPersistenceAdapter;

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

    @Autowired(required = false)
    protected com.baobab.core.security.BaobabSecrets secrets;

    protected DocumentService(BaobabDB baobabDB, BResourceRegistry resourceRegistry, Class<T> docClass) {
        this.baobabDB = baobabDB;
        this.resourceRegistry = resourceRegistry;
        this.docClass = docClass;
        this.defaultPersistenceAdapter = new com.baobab.core.persistence.FrameworkJdbcPersistenceAdapter(baobabDB);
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
        Optional<DocumentService<? extends BaobabDocument>> typedService = resolveTypedService(documentType);
        if (typedService.isPresent() && shouldDelegateToTypedService(typedService.get(), doc)) {
            return delegateSaveToTypedService(documentType, doc, typedService.get());
        }
        long startedAt = System.nanoTime();
        doc.setResourceType(documentType);
        BResourceDefinition definition = resourceRegistry.getRequired(documentType);
        boolean hadDocumentIdentityBeforeSave = hadDocumentIdentity(doc);
        hydrateDocument(documentType, doc, doc.getData());
        prepareForSave(definition, doc);
        T oldDoc = loadExistingDocumentForHooks(definition, documentType, doc, hadDocumentIdentityBeforeSave);
        HookContext lifecycleContext = buildHookContext(documentType, doc, oldDoc);
        boolean storedBefore = hadDocumentIdentityBeforeSave && (oldDoc != null
                || (!shouldLoadOldDocument(definition, documentType, doc) && overridesLifecycle()
                        && storedAlready(definition, documentType, doc)));
        if (storedBefore) {
            return runSave(definition, documentType, doc, lifecycleContext, startedAt);
        }
        java.util.Map<BaobabDocument, Boolean> creating = new java.util.IdentityHashMap<>(CREATING.orElse(java.util.Map.of()));
        creating.put(doc, Boolean.TRUE);
        return ScopedValue.where(CREATING, creating).call(() -> runSave(definition, documentType, doc, lifecycleContext, startedAt));
    }

    /** Documents being inserted by the running save, by identity, so nested saves keep their own answer. */
    private static final ScopedValue<java.util.Map<BaobabDocument, Boolean>> CREATING = ScopedValue.newInstance();

    /**
     * Whether {@code doc} is being inserted by the save now running, for use in {@code beforeValidate},
     * {@code validate}, {@code beforeSave} and {@code afterSave}. Its id and timestamps are already set by
     * then, so they cannot tell.
     */
    protected boolean isNew(T doc) {
        return CREATING.isBound() && CREATING.get().containsKey(doc);
    }

    private static final java.util.Map<Class<?>, Boolean> OVERRIDES_LIFECYCLE = new java.util.concurrent.ConcurrentHashMap<>();

    /** Only a service with its own lifecycle methods can ask {@link #isNew}, so only it pays for the lookup. */
    private boolean overridesLifecycle() {
        return OVERRIDES_LIFECYCLE.computeIfAbsent(getClass(), type -> {
            for (Class<?> current = type; current != null && current != DocumentService.class; current = current.getSuperclass()) {
                for (java.lang.reflect.Method method : current.getDeclaredMethods()) {
                    if (java.util.Set.of("beforeValidate", "validate", "beforeSave", "afterSave").contains(method.getName())
                            && method.getParameterCount() == 1) {
                        return true;
                    }
                }
            }
            return false;
        });
    }

    private boolean storedAlready(BResourceDefinition definition, String documentType, T doc) {
        if (doc.getName() != null && !doc.getName().isBlank()) {
            return getDocument(documentType, doc.getName()).isPresent();
        }
        return doc.getId() != null
                && resolvePersistenceAdapter(definition, doc).findById(definition, docClass, doc.getId()).isPresent();
    }

    private T runSave(BResourceDefinition definition, String documentType, T doc, HookContext lifecycleContext,
                      long startedAt) {

        beforeValidate(doc);
        fireHook(documentType, HookEvent.BEFORE_VALIDATE, doc, lifecycleContext);

        validate(doc);

        beforeSave(doc);
        fireHook(documentType, HookEvent.BEFORE_SAVE, doc, lifecycleContext);

        requireUniqueValues(definition, documentType, doc);
        requireColumnLengths(definition, doc);
        sealSecrets(definition, documentType, doc);
        T saved = resolvePersistenceAdapter(definition, doc).save(definition, docClass, doc);
        saved.setResourceType(documentType);
        boolean markSaved = saved != doc && isNew(doc);
        if (markSaved) {
            CREATING.get().put(saved, Boolean.TRUE);
        }
        try {
            afterSave(saved);
        } finally {
            if (markSaved) {
                CREATING.get().remove(saved);
            }
        }
        fireHook(documentType, HookEvent.AFTER_SAVE, saved, lifecycleContext);
        if (lifecycleContext.oldDocument() != null && !java.util.Objects.equals(lifecycleContext.oldDocument().getName(), saved.getName()))
            evictCachedDocument(definition, documentType, (T) lifecycleContext.oldDocument());
        cacheDocument(definition, documentType, saved);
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
        Optional<DocumentService<? extends BaobabDocument>> typedService = resolveTypedService(documentType);
        if (typedService.isPresent() && shouldDelegateToTypedService(typedService.get(), doc)) {
            delegateDeleteToTypedService(documentType, doc, typedService.get());
            recordOperationMetric(BaobabConstants.Metrics.DOCUMENT_DELETE, startedAt, documentType);
            return;
        }
        BResourceDefinition definition = resourceRegistry.getRequired(documentType);
        if (definition.single()) {
            throw new BaobabValidationException(definition.resourceLabel() + " cannot be deleted; change its values instead.");
        }
        T oldDoc = loadExistingDocumentForHooks(definition, documentType, doc);
        HookContext lifecycleContext = buildHookContext(documentType, doc, oldDoc);

        beforeDelete(doc);
        fireHook(documentType, HookEvent.BEFORE_DELETE, doc, lifecycleContext);

        resolvePersistenceAdapter(definition, doc).delete(definition, docClass, doc.getName());
        evictCachedDocument(definition, documentType, doc);

        afterDelete(doc);
        fireHook(documentType, HookEvent.AFTER_DELETE, doc, lifecycleContext);
        recordOperationMetric(BaobabConstants.Metrics.DOCUMENT_DELETE, startedAt, documentType);
    }

    @Transactional(readOnly = true)
    @SuppressWarnings("unchecked")
    /** How many records match {@code filters}, or empty when the document's store cannot count. */
    public java.util.OptionalLong count(String documentType, List<FilterCriterion> filters) {
        BResourceDefinition definition = resourceRegistry.getRequired(documentType);
        return resolvePersistenceAdapter(definition, null).count(definition, filters);
    }

    public List<T> getList(String documentType, List<FilterCriterion> filters, int limit, int offset) {
        return getList(documentType, filters, null, limit, offset);
    }

    /** A page of records in {@code order}, or newest first when it is null. */
    public List<T> getList(String documentType, List<FilterCriterion> filters,
            com.baobab.core.persistence.ListOrder order, int limit, int offset) {
        long startedAt = System.nanoTime();
        BResourceDefinition definition = resourceRegistry.getRequired(documentType);
        if (docClass != BaobabDocument.class && docClass.getSimpleName().equals(documentType)) {
            List<T> results = resolvePersistenceAdapter(definition, null).getList(
                    definition,
                    docClass,
                    filters,
                    order,
                    limit,
                    offset);
            results.forEach(document -> document.setResourceType(documentType));
            recordOperationMetric(BaobabConstants.Metrics.DOCUMENT_LIST, startedAt, documentType);
            return results;
        }
        if (serviceRegistry != null) {
            var service = serviceRegistry.getServiceByName(documentType);
            if (service.isPresent() && service.get().getDocClass() != BaobabDocument.class) {
                return (List<T>) service.get().getList(documentType, filters, order, limit, offset).stream()
                        .map(document -> adaptDocumentForGenericCaller(documentType, document))
                        .toList();
            }
        }
        List<T> results = (List<T>) resolvePersistenceAdapter(definition, null).getList(definition, docClass, filters, order, limit, offset);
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
                return service.get().getDocument(documentType, key)
                        .map(document -> (T) adaptDocumentForGenericCaller(documentType, document));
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

    /**
     * The record of a single document type: the saved one, or a new unsaved one with the type's default values.
     * Save it with {@link #save}; the first save creates it.
     */
    @Transactional(readOnly = true)
    public T getSingle(String documentType) {
        BResourceDefinition definition = resourceRegistry.getRequired(documentType);
        if (!definition.single()) {
            throw new BaobabValidationException(definition.resourceLabel() + " is not a single document type.");
        }
        return getDocument(documentType, documentType).orElseGet(() -> newSingle(definition, documentType));
    }

    @SuppressWarnings("unchecked")
    private T newSingle(BResourceDefinition definition, String documentType) {
        T fresh;
        if (docClass != BaobabDocument.class && docClass.getSimpleName().equals(documentType)) {
            try {
                var constructor = docClass.getDeclaredConstructor();
                constructor.setAccessible(true);
                fresh = constructor.newInstance();
            } catch (ReflectiveOperationException exception) {
                throw new BaobabPersistenceException("Cannot create a " + docClass.getSimpleName(), exception);
            }
        } else {
            fresh = (T) new GenericDocument();
        }
        fresh.setResourceType(documentType);
        fresh.setName(documentType);
        if (definition.tenantScoped()) {
            TenantContext.current().map(execution -> execution.tenantId()).ifPresent(fresh::setTenantId);
        }
        applyDefaultValues(definition, fresh);
        return fresh;
    }

    @Transactional(readOnly = true)
    public Optional<T> findById(Object id) {
        UUID parsedId = BaobabUuidUtils.parseUuid(id)
                .orElseThrow(() -> new BaobabValidationException("Document id must be a valid UUID"));
        if (docClass == BaobabDocument.class) {
            throw new BaobabConfigurationException("findById(Object) requires a typed DocumentService");
        }
        String documentType = docClass.getSimpleName();
        BResourceDefinition definition = resourceRegistry.getRequired(documentType);
        Optional<T> loaded = resolvePersistenceAdapter(definition, null).findById(definition, docClass, parsedId);
        loaded.ifPresent(document -> {
            document.setResourceType(documentType);
            cacheDocument(definition, documentType, document);
        });
        return loaded;
    }

    public T hydrateDocument(String documentType, T document, Map<String, Object> values) {
        BResourceDefinition definition = resourceRegistry.getRequired(documentType);
        document.setResourceType(documentType);
        applyIncomingValues(definition, document, values);
        return document;
    }

    public Map<String, Object> toDocumentMap(String documentType, T document) {
        BResourceDefinition definition = resourceRegistry.getRequired(documentType);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put(BaobabConstants.FIELD_ID, document.getId());
        payload.put(BaobabConstants.FIELD_NAME, document.getName());
        payload.put(BaobabConstants.FIELD_TENANT_ID, document.getTenantId());
        payload.put(BaobabConstants.FIELD_OWNER, document.getOwner());
        payload.put(BaobabConstants.FIELD_CREATED_BY, document.getCreatedBy());
        payload.put(BaobabConstants.FIELD_CREATED_AT, document.getCreatedAt());
        payload.put(BaobabConstants.FIELD_MODIFIED_BY, document.getModifiedBy());
        payload.put(BaobabConstants.FIELD_MODIFIED_AT, document.getModifiedAt());
        payload.put(BaobabConstants.FIELD_VERSION, document.getVersion());
        payload.put(BaobabConstants.FIELD_DOCSTATUS, document.getDocstatus());

        for (var field : definition.fields()) {
            Object value = document.fieldValue(field.fieldname());
            payload.put(field.fieldname(), serializeDocumentValue(field.options(), value));
        }
        return payload;
    }

    /**
     * Runs a {@code @BaobabMethod} in one transaction, so every save it makes commits or rolls back together.
     * Exceptions it throws reach the caller unchanged; a validation message stays a 400 with its text.
     */
    @Transactional
    public Object callWhitelistedMethod(String methodName, T doc, Map<String, Object> args) {
        String documentType = resolveDocumentType(doc);
        Optional<DocumentService<? extends BaobabDocument>> typedService = resolveTypedService(documentType);
        if (typedService.isPresent() && shouldDelegateToTypedService(typedService.get(), doc)) {
            return delegateMethodCall(documentType, methodName, doc, args, typedService.get());
        }
        Method method = findWhitelistedMethod(methodName);
        try {
            return method.invoke(this, doc, args);
        } catch (java.lang.reflect.InvocationTargetException invocation) {
            Throwable cause = invocation.getCause();
            if (cause instanceof RuntimeException runtime) {
                throw runtime;
            }
            if (cause instanceof Error error) {
                throw error;
            }
            throw new BaobabPersistenceException("Failed to call whitelisted method: " + methodName, cause);
        } catch (IllegalAccessException exception) {
            throw new BaobabPersistenceException("Failed to call whitelisted method: " + methodName, exception);
        }
    }

    /** The permission a caller needs to run {@code methodName} on {@code documentType} from outside. */
    public String requiredMethodPermission(String documentType, String methodName) {
        return BaobabDocumentPermission.normalizeAction(
                methodOwner(documentType).findWhitelistedMethod(methodName).getAnnotation(BaobabMethod.class).permission());
    }

    /**
     * The methods callers may run on {@code documentType}, by name, with the permission each needs. Permissions
     * other than the standard ones are the document's own actions, offered when granting a role.
     */
    public java.util.SortedMap<String, String> declaredMethods(String documentType) {
        java.util.SortedMap<String, String> methods = new java.util.TreeMap<>();
        for (Method method : methodOwner(documentType).getClass().getMethods()) {
            BaobabMethod annotation = method.getAnnotation(BaobabMethod.class);
            if (annotation != null) {
                methods.put(method.getName(), BaobabDocumentPermission.normalizeAction(annotation.permission()));
            }
        }
        return methods;
    }

    /** The methods marked {@code @BaobabMethod(assistant = true)}, by name, with the permission each needs. */
    public java.util.SortedMap<String, String> assistantMethods(String documentType) {
        java.util.SortedMap<String, String> methods = new java.util.TreeMap<>();
        for (Method method : methodOwner(documentType).getClass().getMethods()) {
            BaobabMethod annotation = method.getAnnotation(BaobabMethod.class);
            if (annotation != null && annotation.assistant()) {
                methods.put(method.getName(), BaobabDocumentPermission.normalizeAction(annotation.permission()));
            }
        }
        return methods;
    }

    /**
     * The document's own actions, offered when granting a role: those its {@code @BaobabMethod}s ask for, and
     * those its service declares with {@code @BaobabActions} for code that checks them itself.
     */
    public java.util.SortedSet<String> declaredActions(String documentType) {
        java.util.SortedSet<String> actions = new java.util.TreeSet<>();
        declaredMethods(documentType).values().stream()
                .filter(permission -> !isStandardPermission(permission))
                .forEach(actions::add);
        DocumentService<? extends BaobabDocument> owner = methodOwner(documentType);
        com.baobab.core.controller.BaobabActions declared = org.springframework.core.annotation.AnnotationUtils
                .findAnnotation(org.springframework.aop.support.AopUtils.getTargetClass(owner),
                        com.baobab.core.controller.BaobabActions.class);
        if (declared != null) {
            for (String action : declared.value()) {
                String normalized = BaobabDocumentPermission.normalizeAction(action);
                if (!normalized.isEmpty() && !isStandardPermission(normalized)) {
                    actions.add(normalized);
                }
            }
        }
        if (resourceRegistry.find(documentType).filter(BResourceDefinition::shareable).isPresent()) {
            actions.add(com.baobab.core.security.BaobabRecordAccess.SHARE);
        }
        return actions;
    }

    /** True for access, read, create, write, delete and design; false for a document's own actions. */
    public static boolean isStandardPermission(String permission) {
        return STANDARD_PERMISSIONS.contains(BaobabDocumentPermission.normalizeAction(permission));
    }

    private static final Set<String> STANDARD_PERMISSIONS = Set.of("access", "read", "create", "write", "delete", "design");

    private DocumentService<? extends BaobabDocument> methodOwner(String documentType) {
        return resolveTypedService(documentType)
                .filter(service -> service != this)
                .<DocumentService<? extends BaobabDocument>>map(service -> service)
                .orElse(this);
    }

    private Method findWhitelistedMethod(String methodName) {
        for (Method method : getClass().getMethods()) {
            if (method.getName().equals(methodName) && method.isAnnotationPresent(BaobabMethod.class)) {
                return method;
            }
        }
        throw new BaobabNotFoundException("Whitelisted method", methodName);
    }

    private void fireHook(String documentType, HookEvent event, T doc, HookContext lifecycleContext) {
        if (hookManager != null) {
            hookManager.fire(documentType, event, doc, lifecycleContext);
        }
    }

    private HookContext buildHookContext(String documentType, T doc, T oldDoc) {
        return HookContext.fromTenantContext(
                doc,
                oldDoc,
                HookEvent.BEFORE_VALIDATE,
                Map.of(BaobabConstants.Metadata.DOCUMENT_TYPE, documentType));
    }

    private T loadExistingDocumentForHooks(BResourceDefinition definition, String documentType, T doc) {
        return loadExistingDocumentForHooks(definition, documentType, doc, true);
    }

    private T loadExistingDocumentForHooks(
            BResourceDefinition definition,
            String documentType,
            T doc,
            boolean hadDocumentIdentityBeforeSave) {
        if (!hadDocumentIdentityBeforeSave) {
            return null;
        }
        if (!shouldLoadOldDocument(definition, documentType, doc)) {
            return null;
        }
        if (doc.getName() != null && !doc.getName().isBlank()) {
            return getDocument(documentType, doc.getName()).orElse(null);
        }
        if (doc.getId() != null) {
            return resolvePersistenceAdapter(definition, doc).findById(definition, docClass, doc.getId()).orElse(null);
        }
        return null;
    }

    private boolean hadDocumentIdentity(T doc) {
        return (doc.getName() != null && !doc.getName().isBlank()) || doc.getId() != null;
    }

    protected String persistenceAdapterKey() {
        return null;
    }

    /**
     * Whether reads may be served from the shared document cache. Return false for documents that
     * the framework also changes outside the lifecycle, such as job status claims.
     */
    protected boolean cachesDocuments() {
        return true;
    }

    protected boolean shouldLoadOldDocument(BResourceDefinition definition, String documentType, T doc) {
        if ((doc.getName() == null || doc.getName().isBlank()) && doc.getId() == null) {
            return false;
        }
        if (definition.trackChanges()) {
            return true;
        }
        return hookManager != null && hookManager.hasSyncHooks(
                documentType,
                HookEvent.BEFORE_SAVE,
                HookEvent.AFTER_SAVE,
                HookEvent.BEFORE_DELETE,
                HookEvent.AFTER_DELETE);
    }

    private DocumentPersistenceAdapter resolvePersistenceAdapter() {
        return resolvePersistenceAdapter(null, null);
    }

    private Optional<DocumentService<? extends BaobabDocument>> resolveTypedService(String documentType) {
        if (docClass != BaobabDocument.class || serviceRegistry == null) {
            return Optional.empty();
        }
        return serviceRegistry.getServiceByName(documentType)
                .filter(service -> service.getDocClass() != BaobabDocument.class && service.getDocClass() != GenericDocument.class);
    }

    private DocumentPersistenceAdapter resolvePersistenceAdapter(T doc) {
        return resolvePersistenceAdapter(null, doc);
    }

    private DocumentPersistenceAdapter resolvePersistenceAdapter(BResourceDefinition definition, T doc) {
        String adapterKey = doc != null && doc.persistenceAdapterKey() != null && !doc.persistenceAdapterKey().isBlank()
                ? doc.persistenceAdapterKey()
                : persistenceAdapterKey();
        if ((adapterKey == null || adapterKey.isBlank()) && definition != null) {
            adapterKey = definition.persistenceAdapter();
        }
        if ((adapterKey == null || adapterKey.isBlank()) && doc != null) {
            adapterKey = resourceRegistry.getRequired(resolveDocumentType(doc)).persistenceAdapter();
        }
        if (persistenceAdapterRegistry != null) {
            Optional<DocumentPersistenceAdapter> adapter = persistenceAdapterRegistry.find(adapterKey);
            if (adapter.isPresent()) {
                return adapter.get();
            }
        }
        if (definition != null && (definition.virtualDocument() || (adapterKey != null && !adapterKey.isBlank()))) {
            throw new BaobabConfigurationException(
                    "No persistence adapter was registered for document "
                            + definition.resourceName()
                            + " using key "
                            + adapterKey);
        }
        return defaultPersistenceAdapter;
    }

    private Optional<T> getCachedDocument(BResourceDefinition definition, String documentType, String key) {
        // A write transaction must read its own database changes, never a shared snapshot.
        if (TransactionSynchronizationManager.isActualTransactionActive()
                && !TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
            return Optional.empty();
        }
        if (!cachesDocuments() || documentCacheManager == null || objectMapper == null || key == null || key.isBlank()) {
            return Optional.empty();
        }
        BaobabCacheRegion region = documentCacheManager.region(
                BaobabConstants.CacheRegions.DOCUMENTS,
                definition.tenantScoped() ? CacheScope.TENANT : CacheScope.GLOBAL);
        return region.get(documentCacheKey(documentType, key), String.class)
                .map(snapshot -> deserializeCachedDocument(snapshot, documentType, cacheDocumentType()))
                .map(document -> {
                    document.setResourceType(documentType);
                    return document;
                });
    }

    private void cacheDocument(BResourceDefinition definition, String documentType, T document) {
        if (!cachesDocuments() || documentCacheManager == null || objectMapper == null
                || document.getName() == null || document.getName().isBlank()) {
            return;
        }
        BaobabCacheRegion region = documentCacheManager.region(
                BaobabConstants.CacheRegions.DOCUMENTS,
                definition.tenantScoped() ? CacheScope.TENANT : CacheScope.GLOBAL);
        try {
            String snapshot = objectMapper.writeValueAsString(internalSnapshot(documentType, document));
            String name = document.getName();
            String id = document.getId() == null ? null : document.getId().toString();
            CommittedEffects.run(() -> {
                region.put(documentCacheKey(documentType, name), snapshot, Duration.ofMinutes(5));
                if (id != null && !id.equals(name)) {
                    region.put(documentCacheKey(documentType, id), snapshot, Duration.ofMinutes(5));
                }
            });
        } catch (JacksonException exception) {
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
        String name = document.getName();
        String id = document.getId() == null ? null : document.getId().toString();
        CommittedEffects.run(() -> {
            region.evict(documentCacheKey(documentType, name));
            if (id != null && !id.equals(name)) {
                region.evict(documentCacheKey(documentType, id));
            }
        });
    }

    @SuppressWarnings("unchecked")
    private T deserializeCachedDocument(String snapshot, String documentType, Class<? extends BaobabDocument> type) {
        try {
            Map<String, Object> values = objectMapper.readValue(snapshot, LinkedHashMap.class);
            var constructor = type.getDeclaredConstructor();
            constructor.setAccessible(true);
            BaobabDocument document = constructor.newInstance();
            hydrateDocument(documentType, (T) document, values);
            return (T) document;
        } catch (ReflectiveOperationException exception) {
            throw new BaobabPersistenceException("Failed to instantiate cached document for " + type.getSimpleName(), exception);
        } catch (JacksonException exception) {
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
        String actor = TenantContext.current()
                .map(execution -> execution.userId())
                .filter(value -> value != null && !value.isBlank())
                .orElse(BaobabConstants.DEFAULT_ACTOR);
        if (doc.getId() == null) {
            doc.setId(UUID.randomUUID());
        }
        if (definition.single()) {
            if (doc.getName() != null && !doc.getName().isBlank() && !definition.resourceName().equals(doc.getName())) {
                throw new BaobabValidationException(definition.resourceLabel() + " has one record, named "
                        + definition.resourceName() + ".");
            }
            doc.setName(definition.resourceName());
        } else if (doc.getName() == null || doc.getName().isBlank()) {
            doc.setName(resolveDocumentName(definition, doc));
        }
        if (definition.tenantScoped() && (doc.getTenantId() == null || doc.getTenantId().isBlank())) {
            doc.setTenantId(TenantContext.requireTenantId());
        } else if (doc.getTenantId() == null || doc.getTenantId().isBlank()) {
            doc.setTenantId(BaobabConstants.DEFAULT_TENANT);
        }
        if (doc.getOwner() == null || doc.getOwner().isBlank()) {
            doc.setOwner(actor);
        }
        if (doc.getCreatedBy() == null || doc.getCreatedBy().isBlank()) {
            doc.setCreatedBy(actor);
        }
        doc.setModifiedBy(actor);
        if (doc.getCreatedAt() == null) {
            doc.setCreatedAt(now);
        }
        doc.setModifiedAt(now);
        if (doc.getDocstatus() == null) {
            doc.setDocstatus(BaobabConstants.DOCSTATUS_DRAFT);
        }
        applyDefaultValues(definition, doc);
    }

    /**
     * Encrypts every plain value in a Secret field, after hooks have run, so nothing unencrypted reaches the database.
     * Child-table rows are bound to their parent record, table and column.
     */
    /**
     * Refuses a save that would give a {@code unique} field a value another record of the tenant already holds.
     * Empty values are not compared and are stored as NULL, so several records may leave the field blank. This runs after the
     * {@code beforeSave} hooks, which may still set values; the unique index that schema sync adds to physical
     * columns closes the gap between this check and the insert when two saves race.
     */
    private void requireUniqueValues(BResourceDefinition definition, String documentType, T doc) {
        for (BFieldDefinition field : definition.fields()) {
            if (!field.unique() || field.fieldtype() == BFieldType.SECRET || field.fieldtype() == BFieldType.TABLE) continue;
            Object value = readFieldValue(doc, field);
            if (value instanceof String text && text.isBlank()) {
                // Blank is "no value": stored as NULL, which a unique index allows on many records.
                writeFieldValue(doc, field, null);
                continue;
            }
            if (value == null) continue;
            List<T> holders = resolvePersistenceAdapter(definition, doc).getList(definition, docClass,
                    List.of(new FilterCriterion(field.fieldname(), com.baobab.core.persistence.SqlFilterOperator.EQ, value)), 2, 0);
            boolean takenByAnother = holders.stream().anyMatch(other -> doc.getId() == null || !doc.getId().equals(other.getId()));
            if (takenByAnother) {
                throw new BaobabValidationException(field.label() + " must be unique: another " + definition.resourceLabel()
                        + " already has \"" + value + "\".");
            }
        }
    }

    /**
     * Refuses text longer than the varchar column behind a physical Data, Select or plain Link field, so the person
     * gets the field's name instead of a database error.
     */
    private void requireColumnLengths(BResourceDefinition definition, T doc) {
        int limit = com.baobab.core.generator.BaobabGeneratorService.VARCHAR_LENGTH;
        for (BFieldDefinition field : definition.fields()) {
            if (field.storage() != FieldStorage.PHYSICAL) continue;
            BFieldType type = field.fieldtype();
            boolean varchar = type == null || type == BFieldType.DATA || type == BFieldType.SELECT
                    || (type == BFieldType.LINK && !isManagedLinkField(field));
            if (varchar && readFieldValue(doc, field) instanceof String text && text.length() > limit) {
                throw new BaobabValidationException(field.label() + " can hold at most " + limit + " characters ("
                        + text.length() + " given).");
            }
        }
    }

    private void sealSecrets(BResourceDefinition definition, String documentType, BaobabDocument doc) {
        for (BFieldDefinition field : definition.fields()) {
            if (field.fieldtype() == BFieldType.SECRET) {
                Object value = readFieldValue(doc, field);
                if (value instanceof String text && !text.isEmpty() && !com.baobab.core.security.BaobabSecrets.isSealed(text)) {
                    writeFieldValue(doc, field, requireSecrets().seal(text, doc.getTenantId(), documentType, doc.getId(), field.fieldname()));
                } else if (value != null && !(value instanceof String)) {
                    throw new BaobabValidationException(field.label() + " must be text.");
                }
            } else if (field.fieldtype() == BFieldType.TABLE && field.options() != null) {
                BResourceDefinition child = resourceRegistry.find(field.options()).orElse(null);
                if (child == null || child.fields().stream().noneMatch(column -> column.fieldtype() == BFieldType.SECRET)) continue;
                Object rows = readFieldValue(doc, field);
                if (!(rows instanceof List<?> list)) continue;
                for (Object row : list) {
                    for (BFieldDefinition column : child.fields()) {
                        if (column.fieldtype() != BFieldType.SECRET) continue;
                        Object value = row instanceof BaobabDocument rowDocument ? readFieldValue(rowDocument, column)
                                : row instanceof Map<?, ?> map ? map.get(column.fieldname()) : null;
                        if (!(value instanceof String text) || text.isEmpty() || com.baobab.core.security.BaobabSecrets.isSealed(text)) continue;
                        String sealed = requireSecrets().seal(text, doc.getTenantId(), documentType, doc.getId(), field.fieldname() + "." + column.fieldname());
                        if (row instanceof BaobabDocument rowDocument) writeFieldValue(rowDocument, column, sealed);
                        else if (row instanceof Map<?, ?> map) ((Map<String, Object>) map).put(column.fieldname(), sealed);
                    }
                }
            }
        }
    }

    private com.baobab.core.security.BaobabSecrets requireSecrets() {
        if (secrets == null) throw new BaobabConfigurationException("Secret fields are not available in this server.");
        return secrets;
    }

    private Object readFieldValue(BaobabDocument document, BFieldDefinition field) {
        BeanWrapper wrapper = PropertyAccessorFactory.forBeanPropertyAccess(document);
        String property = toCamelCase(field.fieldname());
        if (wrapper.isReadableProperty(property)) return wrapper.getPropertyValue(property);
        return document.getData().get(field.fieldname());
    }

    private void writeFieldValue(BaobabDocument document, BFieldDefinition field, String value) {
        BeanWrapper wrapper = PropertyAccessorFactory.forBeanPropertyAccess(document);
        String property = toCamelCase(field.fieldname());
        if (wrapper.isWritableProperty(property)) {
            wrapper.setPropertyValue(property, value);
            if (field.storage() == FieldStorage.PHYSICAL) return;
        }
        document.getData().put(field.fieldname(), value);
    }

    private String resolveDocumentName(BResourceDefinition definition, T doc) {
        String autoname = definition.autoname();
        if (autoname == null || autoname.isBlank() || "UUID".equalsIgnoreCase(autoname)) {
            return doc.getId().toString();
        }
        if (autoname.startsWith("field:")) {
            String fieldname = autoname.substring("field:".length()).trim();
            Object value = doc.fieldValue(fieldname);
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
                    definition.userCannotCreate(),
                    definition.virtualDocument(),
                    definition.persistenceAdapter(),
                    definition.single(),
                    definition.fields());
            return namingService.nextName(synthetic, tenantIdForNaming(definition, doc));
        }
        if (namingService != null && namingService.hasPattern(definition)) {
            return namingService.nextName(
                    definition,
                    tenantIdForNaming(definition, doc),
                    fieldname -> doc.fieldValue(fieldname));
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
        DocumentPersistenceAdapter adapter = resolvePersistenceAdapter(definition, null);
        Optional<T> loaded = adapter.getDocument(definition, type, key);
        if (loaded.isEmpty()) {
            Optional<UUID> parsedId = BaobabUuidUtils.parseUuid(key);
            if (parsedId.isPresent()) {
                loaded = adapter.findById(definition, type, parsedId.get());
            }
        }
        loaded.ifPresent(document -> {
            document.setResourceType(documentType);
            cacheDocument(definition, documentType, document);
        });
        return loaded;
    }

    private Class<? extends BaobabDocument> cacheDocumentType() {
        return docClass == BaobabDocument.class ? GenericDocument.class : docClass;
    }

    private void applyDefaultValues(BResourceDefinition definition, T doc) {
        for (var field : definition.fields()) {
            if (field.defaultValue() == null) {
                continue;
            }
            Object currentValue = doc.fieldValue(field.fieldname());
            if (currentValue == null || (currentValue instanceof String value && value.isBlank())) {
                setDocumentFieldValue(doc, field, com.baobab.core.metadata.FieldDefaults.resolve(field));
            }
        }
    }

    private void applyIncomingValues(BResourceDefinition definition, BaobabDocument document, Map<String, Object> values) {
        if (values == null || values.isEmpty()) {
            return;
        }
        Map<String, Object> incoming = new LinkedHashMap<>(values);
        for (var field : definition.fields()) {
            if (!incoming.containsKey(field.fieldname())) {
                continue;
            }
            setDocumentFieldValue(document, field, incoming.remove(field.fieldname()));
        }
        incoming.forEach((fieldname, value) -> {
            if (isBaseDocumentField(fieldname)) {
                setSystemField(document, fieldname, value);
                return;
            }
            document.getData().put(fieldname, value);
        });
    }

    private void setDocumentFieldValue(BaobabDocument document, BFieldDefinition field, Object value) {
        BeanWrapper wrapper = PropertyAccessorFactory.forBeanPropertyAccess(document);
        String propertyName = toCamelCase(field.fieldname());
        Object resolvedValue = resolveIncomingFieldValue(field, value);
        if (field.fieldtype() == BFieldType.TABLE) {
            resolvedValue = resolveIncomingTableFieldValue(field, resolvedValue);
        }
        Object normalizedValue = normalizeGenericFieldValue(field, resolvedValue);
        if (wrapper.isWritableProperty(propertyName)) {
            Class<?> propertyType = wrapper.getPropertyType(propertyName);
            Object converted = convertIncomingValue(resolvedValue, propertyType);
            wrapper.setPropertyValue(propertyName, converted);
            if (field.storage() != FieldStorage.PHYSICAL) {
                if (normalizedValue == null) {
                    document.getData().remove(field.fieldname());
                } else {
                    document.getData().put(field.fieldname(), normalizedValue);
                }
            }
            return;
        }
        if (normalizedValue == null) {
            document.getData().remove(field.fieldname());
            return;
        }
        if (field.storage() == FieldStorage.PHYSICAL && document instanceof GenericDocument genericDocument) {
            genericDocument.getData().put(field.fieldname(), normalizedValue);
            return;
        }
        document.getData().put(field.fieldname(), normalizedValue);
    }

    private Object convertIncomingValue(Object value, Class<?> targetType) {
        if (value == null || targetType == null || targetType.isInstance(value)) {
            return value;
        }
        if (value instanceof String textValue && textValue.isBlank() && targetType != String.class) {
            return null;
        }
        if (objectMapper != null) {
            try {
                return objectMapper.convertValue(value, targetType);
            } catch (JacksonException exception) {
                throw new IllegalArgumentException(exception.getMessage(), exception); // A bad value, not a server fault.
            }
        }
        return value;
    }

    @SuppressWarnings("unchecked")
    private Object resolveIncomingTableFieldValue(BFieldDefinition field, Object value) {
        if (value == null) {
            return null;
        }
        if (!(value instanceof List<?> listValue)) {
            throw new BaobabValidationException(
                    "Table field [" + field.fieldname() + "] must receive a list payload");
        }
        if (field.options() == null || field.options().isBlank()) {
            return value;
        }

        BResourceDefinition childDefinition = resourceRegistry.getRequired(field.options());
        Class<? extends BaobabDocument> childDocumentClass = resolveChildDocumentClass(field.options());
        List<BaobabDocument> children = new ArrayList<>(listValue.size());
        for (Object entry : listValue) {
            if (entry == null) {
                continue;
            }
            if (entry instanceof BaobabDocument childDocument) {
                childDocument.setResourceType(field.options());
                children.add(childDocument);
                continue;
            }
            if (!(entry instanceof Map<?, ?> rawMap)) {
                throw new BaobabValidationException(
                        "Table field [" + field.fieldname() + "] received an unsupported row payload type");
            }
            BaobabDocument childDocument = instantiateDocument(childDocumentClass);
            childDocument.setResourceType(field.options());
            Map<String, Object> rowValues = new LinkedHashMap<>();
            rawMap.forEach((key, rowValue) -> rowValues.put(String.valueOf(key), rowValue));
            applyIncomingValues(childDefinition, childDocument, rowValues);
            children.add(childDocument);
        }
        return children;
    }

    private Object normalizeGenericFieldValue(BFieldDefinition field, Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof String textValue && textValue.isBlank()) {
            return switch (field.fieldtype()) {
                case DATA, SELECT, TEXT -> value;
                default -> null;
            };
        }
        if (field.fieldtype() == BFieldType.LINK) {
            return BaobabUuidUtils.parseUuid(value).map(uuid -> (Object) uuid).orElse(value);
        }
        if (field.fieldtype() == BFieldType.MULTISELECT) {
            List<String> values = com.baobab.core.utils.BaobabFieldValues.stringList(value);
            return values.isEmpty() ? null : values;
        }
        return value;
    }

    private Object resolveIncomingFieldValue(BFieldDefinition field, Object value) {
        if (!isManagedLinkField(field) || value == null) {
            return value;
        }
        if (value instanceof BaobabDocument linkedDocument) {
            return linkedDocument.getId();
        }
        if (value instanceof String textValue && textValue.isBlank()) {
            return null;
        }
        Optional<UUID> parsedId = BaobabUuidUtils.parseUuid(value);
        if (parsedId.isPresent()) {
            return parsedId.get();
        }

        String lookupKey = value.toString().trim();
        Optional<? extends BaobabDocument> linkedDocument = resolveLinkedDocument(field.options(), lookupKey);
        if (linkedDocument.isPresent() && linkedDocument.get().getId() != null) {
            return linkedDocument.get().getId();
        }
        throw new BaobabValidationException(
                "Could not resolve link field [" + field.fieldname() + "] for value [" + lookupKey + "]");
    }

    private Optional<? extends BaobabDocument> resolveLinkedDocument(String documentType, String lookupKey) {
        if (serviceRegistry != null) {
            Optional<DocumentService<? extends BaobabDocument>> targetService = serviceRegistry.getServiceByName(documentType);
            if (targetService.isPresent()) {
                Optional<? extends BaobabDocument> viaService = targetService.get().getDocument(documentType, lookupKey);
                if (viaService.isPresent()) {
                    return viaService;
                }
            }
        }
        BResourceDefinition definition = resourceRegistry.getRequired(documentType);
        Optional<BaobabDocument> document = baobabDB.getDocument(definition, lookupKey);
        if (document.isPresent()) {
            return document;
        }
        return BaobabUuidUtils.parseUuid(lookupKey)
                .flatMap(uuid -> baobabDB.getDocumentById(definition, uuid));
    }

    private Class<? extends BaobabDocument> resolveChildDocumentClass(String documentType) {
        if (serviceRegistry != null) {
            Optional<DocumentService<? extends BaobabDocument>> targetService = serviceRegistry.getServiceByName(documentType);
            if (targetService.isPresent() && targetService.get().getDocClass() != BaobabDocument.class) {
                return targetService.get().getDocClass();
            }
        }
        return GenericDocument.class;
    }

    private BaobabDocument instantiateDocument(Class<? extends BaobabDocument> type) {
        try {
            var constructor = type.getDeclaredConstructor();
            constructor.setAccessible(true);
            return constructor.newInstance();
        } catch (ReflectiveOperationException exception) {
            throw new BaobabConfigurationException(
                    "Failed to instantiate document class " + type.getSimpleName(),
                    exception);
        }
    }

    private boolean isManagedLinkField(BFieldDefinition field) {
        return field.fieldtype() == BFieldType.LINK
                && field.options() != null
                && !field.options().isBlank()
                && resourceRegistry.listAll().stream()
                        .anyMatch(definition -> definition.resourceName().equals(field.options()));
    }

    private boolean isBaseDocumentField(String fieldname) {
        return switch (fieldname) {
            case BaobabConstants.FIELD_ID,
                    BaobabConstants.FIELD_NAME,
                    BaobabConstants.FIELD_TENANT_ID,
                    BaobabConstants.FIELD_OWNER,
                    BaobabConstants.FIELD_CREATED_AT,
                    BaobabConstants.FIELD_MODIFIED_AT,
                    BaobabConstants.FIELD_CREATED_BY,
                    BaobabConstants.FIELD_MODIFIED_BY,
                    BaobabConstants.FIELD_DOCSTATUS,
                    BaobabConstants.FIELD_VERSION -> true;
            default -> false;
        };
    }

    private void setSystemField(BaobabDocument document, String fieldname, Object value) {
        switch (fieldname) {
            case BaobabConstants.FIELD_ID -> document.setId(BaobabUuidUtils.parseUuid(value).orElse(null));
            case BaobabConstants.FIELD_NAME -> document.setName(value == null ? null : value.toString());
            case BaobabConstants.FIELD_TENANT_ID -> document.setTenantId(value == null ? null : value.toString());
            case BaobabConstants.FIELD_OWNER -> document.setOwner(value == null ? null : value.toString());
            case BaobabConstants.FIELD_CREATED_AT -> document.setCreatedAt(convertSystemInstant(value));
            case BaobabConstants.FIELD_MODIFIED_AT -> document.setModifiedAt(convertSystemInstant(value));
            case BaobabConstants.FIELD_CREATED_BY -> document.setCreatedBy(value == null ? null : value.toString());
            case BaobabConstants.FIELD_MODIFIED_BY -> document.setModifiedBy(value == null ? null : value.toString());
            case BaobabConstants.FIELD_DOCSTATUS -> document.setDocstatus((Integer) convertIncomingValue(value, Integer.class));
            case BaobabConstants.FIELD_VERSION -> document.setVersion((Long) convertIncomingValue(value, Long.class));
            default -> {
            }
        }
    }

    private Instant convertSystemInstant(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Instant instant) {
            return instant;
        }
        if (value instanceof String textValue && !textValue.isBlank()) {
            return Instant.parse(textValue);
        }
        return (Instant) convertIncomingValue(value, Instant.class);
    }

    @SuppressWarnings("unchecked")
    private T delegateSaveToTypedService(
            String documentType,
            T doc,
            DocumentService<? extends BaobabDocument> typedService) {
        BaobabDocument typedDocument = coerceDocument(documentType, doc, typedService.getDocClass());
        BaobabDocument saved = (BaobabDocument) ((DocumentService) typedService).save(documentType, typedDocument);
        if (docClass == BaobabDocument.class && doc instanceof GenericDocument) {
            return (T) adaptDocumentForGenericCaller(documentType, saved);
        }
        return (T) saved;
    }

    private void delegateDeleteToTypedService(
            String documentType,
            T doc,
            DocumentService<? extends BaobabDocument> typedService) {
        BaobabDocument typedDocument = coerceDocument(documentType, doc, typedService.getDocClass());
        ((DocumentService) typedService).delete(typedDocument);
    }

    private Object delegateMethodCall(
            String documentType,
            String methodName,
            T doc,
            Map<String, Object> args,
            DocumentService<? extends BaobabDocument> typedService) {
        BaobabDocument typedDocument = coerceDocument(documentType, doc, typedService.getDocClass());
        return ((DocumentService) typedService).callWhitelistedMethod(methodName, typedDocument, args);
    }

    private boolean shouldDelegateToTypedService(DocumentService<? extends BaobabDocument> typedService, BaobabDocument doc) {
        return !typedService.getDocClass().isInstance(doc);
    }

    private BaobabDocument coerceDocument(
            String documentType,
            BaobabDocument source,
            Class<? extends BaobabDocument> targetType) {
        if (targetType.isInstance(source)) {
            source.setResourceType(documentType);
            return source;
        }
        try {
            var constructor = targetType.getDeclaredConstructor();
            constructor.setAccessible(true);
            BaobabDocument target = constructor.newInstance();
            target.setResourceType(documentType);
            target.setId(source.getId());
            target.setName(source.getName());
            target.setTenantId(source.getTenantId());
            target.setOwner(source.getOwner());
            target.setCreatedBy(source.getCreatedBy());
            target.setCreatedAt(source.getCreatedAt());
            target.setModifiedBy(source.getModifiedBy());
            target.setModifiedAt(source.getModifiedAt());
            target.setVersion(source.getVersion());
            target.setDocstatus(source.getDocstatus());
            applyIncomingValues(resourceRegistry.getRequired(documentType), target, source.getData());
            source.getPendingRelatedDocuments().forEach(related -> target.queueRelatedDocument(
                    related.resourceName(),
                    related.document(),
                    related.parentDocumentTypeField(),
                    related.parentIdField()));
            return target;
        } catch (ReflectiveOperationException exception) {
            throw new BaobabConfigurationException(
                    "Failed to instantiate typed document class " + targetType.getSimpleName(),
                    exception);
        }
    }

    /** Internal snapshots retain persisted extension data; public responses remain metadata/field-policy controlled. */
    private Map<String, Object> internalSnapshot(String documentType, T document) {
        Map<String, Object> snapshot = new LinkedHashMap<>(document.getData());
        snapshot.putAll(toDocumentMap(documentType, document));
        return snapshot;
    }

    private GenericDocument adaptDocumentForGenericCaller(String documentType, BaobabDocument source) {
        if (source instanceof GenericDocument genericDocument) {
            genericDocument.setResourceType(documentType);
            return genericDocument;
        }
        GenericDocument generic = new GenericDocument();
        generic.setResourceType(documentType);
        applyIncomingValues(resourceRegistry.getRequired(documentType), generic, internalSnapshot(documentType, (T) source));
        return generic;
    }

    @SuppressWarnings("unchecked")
    private Object serializeDocumentValue(String relatedResourceType, Object value) {
        if (value instanceof BaobabDocument nestedDocument) {
            String nestedType = relatedResourceType != null && !relatedResourceType.isBlank()
                    ? relatedResourceType
                    : nestedDocument.getResourceType() != null && !nestedDocument.getResourceType().isBlank()
                            ? nestedDocument.getResourceType()
                            : nestedDocument.getClass().getSimpleName();
            return toDocumentMap(nestedType, (T) nestedDocument);
        }
        if (value instanceof List<?> list) {
            List<Object> serialized = new ArrayList<>(list.size());
            for (Object entry : list) {
                serialized.add(serializeDocumentValue(relatedResourceType, entry));
            }
            return serialized;
        }
        return value;
    }
}
