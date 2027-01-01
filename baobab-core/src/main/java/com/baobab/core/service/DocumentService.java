package com.baobab.core.service;

import com.baobab.core.Baobab;
import com.baobab.core.cache.BaobabCaches;
import com.baobab.core.controller.BaobabActions;
import com.baobab.core.controller.BaobabMethod;
import com.baobab.core.exception.BaobabConflictException;
import com.baobab.core.generator.BaobabGeneratorService;
import com.baobab.core.limit.RateLimitedMethods;
import com.baobab.core.metadata.FieldDefaults;
import com.baobab.core.persistence.BaobabPages;
import com.baobab.core.persistence.FrameworkJdbcPersistenceAdapter;
import com.baobab.core.persistence.ListCursor;
import com.baobab.core.persistence.ListOrder;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.realtime.RealtimeService;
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
import com.baobab.core.security.BaobabReadableRecords;
import com.baobab.core.security.BaobabRecordAccess;
import com.baobab.core.security.BaobabSecrets;
import com.baobab.core.security.TenantContext;
import com.baobab.core.tree.TreePaths;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.core.utils.CommittedEffects;
import java.lang.reflect.InvocationTargetException;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.Objects;
import java.util.OptionalLong;
import java.util.SortedMap;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.cache.Cache;
import org.springframework.core.annotation.AnnotationUtils;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import com.baobab.core.utils.BaobabUuidUtils;
import org.springframework.util.ClassUtils;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

import java.lang.reflect.Method;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;


/**
 * Abstract base service for all Baobab documents.
 */
@Slf4j
public abstract class DocumentService<T extends BaobabDocument> {

    protected final BaobabDB baobabDB;
    protected final BResourceRegistry resourceRegistry;
    private final DocumentPersistenceAdapter defaultPersistenceAdapter;
    private final DocumentValues values = new DocumentValues(this);
    private final FetchedValues fetchedValues = new FetchedValues(this, values);

    @Getter
    protected final Class<T> docClass;

    @Autowired
    protected HookManager hookManager;

    @Autowired
    protected DocumentServiceRegistry serviceRegistry;

    @Autowired(required = false)
    protected DocumentPersistenceAdapterRegistry persistenceAdapterRegistry;

    @Autowired(required = false)
    protected BaobabCaches documentCaches;

    @Autowired(required = false)
    protected BaobabMetrics metrics;

    @Autowired(required = false)
    protected ObjectMapper objectMapper;

    @Autowired(required = false)
    protected NamingService namingService;

    @Autowired(required = false)
    protected BaobabSecrets secrets;

    /** Looked up when a field fills from a link: it reads documents itself. */
    @Autowired(required = false)
    ObjectProvider<BaobabReadableRecords> readableRecords;

    @Autowired(required = false)
    private ObjectProvider<RealtimeService> realtime;
    @Autowired(required = false)
    private ObjectProvider<TreePaths> treePaths;

    protected DocumentService(BaobabDB baobabDB, BResourceRegistry resourceRegistry, Class<T> docClass) {
        this.baobabDB = baobabDB;
        this.resourceRegistry = resourceRegistry;
        this.docClass = docClass;
        this.defaultPersistenceAdapter = new FrameworkJdbcPersistenceAdapter(baobabDB);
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
        fetchedValues.fill(definition, doc, () -> oldDoc != null || !hadDocumentIdentityBeforeSave ? oldDoc
                : getDocument(documentType, doc.getName()).orElse(null));
        HookContext lifecycleContext = buildHookContext(documentType, doc, oldDoc);
        boolean storedBefore = hadDocumentIdentityBeforeSave && (oldDoc != null
                || (!shouldLoadOldDocument(definition, documentType, doc) && overridesLifecycle()
                        && storedAlready(definition, documentType, doc)));
        if (storedBefore) {
            return runSave(definition, documentType, doc, lifecycleContext, startedAt);
        }
        Map<BaobabDocument, Boolean> creating = new IdentityHashMap<>(CREATING.orElse(Map.of()));
        creating.put(doc, Boolean.TRUE);
        return ScopedValue.where(CREATING, creating).call(() -> runSave(definition, documentType, doc, lifecycleContext, startedAt));
    }

    /** Documents being inserted by the running save, by identity, so nested saves keep their own answer. */
    private static final ScopedValue<Map<BaobabDocument, Boolean>> CREATING = ScopedValue.newInstance();

    /**
     * Whether {@code doc} is being inserted by the save now running, for use in {@code beforeValidate},
     * {@code validate}, {@code beforeSave} and {@code afterSave}. Its id and timestamps are already set by
     * then, so they cannot tell.
     */
    protected boolean isNew(T doc) {
        return CREATING.isBound() && CREATING.get().containsKey(doc);
    }

    private static final Map<Class<?>, Boolean> OVERRIDES_LIFECYCLE = new ConcurrentHashMap<>();

    /** Only a service with its own lifecycle methods can ask {@link #isNew}, so only it pays for the lookup. */
    private boolean overridesLifecycle() {
        return OVERRIDES_LIFECYCLE.computeIfAbsent(getClass(), type -> {
            for (Class<?> current = type; current != null && current != DocumentService.class; current = current.getSuperclass()) {
                for (Method method : current.getDeclaredMethods()) {
                    if (Set.of("beforeValidate", "validate", "beforeSave", "afterSave").contains(method.getName())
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

        FinalDocumentRules.check(resourceRegistry, definition, doc, lifecycleContext.oldDocument());
        beforeValidate(doc);
        fireHook(documentType, HookEvent.BEFORE_VALIDATE, doc, lifecycleContext);

        validate(doc);

        beforeSave(doc);
        fireHook(documentType, HookEvent.BEFORE_SAVE, doc, lifecycleContext);

        requireUniqueValues(definition, documentType, doc);
        requireColumnLengths(definition, doc);
        // Read at most once, and only when a value is about to be refused.
        Supplier<Optional<? extends BaobabDocument>> stored = new Supplier<>() {
            private Optional<? extends BaobabDocument> found;
            @Override public Optional<? extends BaobabDocument> get() {
                if (found == null) {
                    found = doc.getId() == null ? Optional.empty()
                            : resolvePersistenceAdapter(definition, doc).findById(definition, docClass, doc.getId());
                }
                return found;
            }
        };
        values.requireFilled(definition, doc, stored);
        values.requireOfferedChoices(definition, doc, stored);
        values.requireLinkChoices(definition, doc, stored);
        FinalDocumentLinks.refuseCancelled(resourceRegistry, serviceRegistry, definition, doc, lifecycleContext.oldDocument());
        values.sealSecrets(definition, documentType, doc);
        TreePaths trees = trees(definition, doc);
        TreePaths.Change treeChange = trees == null ? null : trees.beforeSave(definition, doc);
        T saved = resolvePersistenceAdapter(definition, doc).save(definition, docClass, doc);
        saved.setResourceType(documentType);
        if (trees != null) trees.afterSave(definition, saved, treeChange);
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
        if (lifecycleContext.oldDocument() != null && !Objects.equals(lifecycleContext.oldDocument().getName(), saved.getName()))
            evictCachedDocument(definition, documentType, (T) lifecycleContext.oldDocument());
        cacheDocument(definition, documentType, saved);
        announceChange(definition);
        recordOperationMetric(BaobabConstants.Metrics.DOCUMENT_SAVE, startedAt, documentType);
        return saved;
    }

    @Transactional
    public T insert(String documentType, T doc) {
        doc.setResourceType(documentType);
        // Inserting only ever adds: a chosen id that already exists is refused, never overwritten.
        if (doc.getId() != null && baobabDB.getDocumentById(resourceRegistry.getRequired(documentType), doc.getId()).isPresent())
            throw new BaobabConflictException(documentType + " " + doc.getId() + " already exists; change it instead.");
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
        FinalDocumentRules.checkDelete(definition, oldDoc != null ? oldDoc : doc);
        HookContext lifecycleContext = buildHookContext(documentType, doc, oldDoc);

        beforeDelete(doc);
        fireHook(documentType, HookEvent.BEFORE_DELETE, doc, lifecycleContext);

        TreePaths trees = trees(definition, doc);
        if (trees != null) trees.beforeDelete(definition, oldDoc != null ? oldDoc : doc);
        resolvePersistenceAdapter(definition, doc).delete(definition, docClass, doc.getName());
        evictCachedDocument(definition, documentType, doc);

        afterDelete(doc);
        fireHook(documentType, HookEvent.AFTER_DELETE, doc, lifecycleContext);
        announceChange(definition);
        recordOperationMetric(BaobabConstants.Metrics.DOCUMENT_DELETE, startedAt, documentType);
    }

    @Transactional(readOnly = true)
    @SuppressWarnings("unchecked")
    /** How many records match {@code filters}, or empty when the document's store cannot count. */
    public OptionalLong count(String documentType, List<FilterCriterion> filters) {
        BResourceDefinition definition = resourceRegistry.getRequired(documentType);
        return resolvePersistenceAdapter(definition, null).count(definition, filters);
    }

    /**
     * How many records match, counting no further than {@code cap}. Use it to show "1,000+" rather than make the
     * database count millions of rows; {@link #count} stays exact.
     */
    public OptionalLong countUpTo(String documentType, List<FilterCriterion> filters, int cap) {
        BResourceDefinition definition = resourceRegistry.getRequired(documentType);
        return resolvePersistenceAdapter(definition, null).countUpTo(definition, filters, cap);
    }

    public List<T> getList(String documentType, List<FilterCriterion> filters, int limit, int offset) {
        return getList(documentType, filters, null, limit, offset);
    }

    /**
     * A page of records in {@code order} (newest first when null), starting after the {@code after} cursor (the first
     * page when null), with the cursor of the next page, or null on the last. Unlike an offset, a cursor seeks to its
     * page, so a deep page costs what the first does. See {@link com.baobab.core.persistence.ListCursor}.
     *
     * <pre>{@code
     * var page = invoices.getPage("Invoice", filters, ListOrder.descending("posting_date"), null, 100);
     * page.records().forEach(this::check);
     * String next = page.next();   // pass it back for the following page; null when there is none
     * }</pre>
     */
    public ListCursor.Page<T> getPage(String documentType, List<FilterCriterion> filters,
            ListOrder order, String after, int size) {
        int limit = BaobabPages.size(size);
        List<T> records = ListCursor.page(filters, order, after, limit,
                (conditions, rows) -> getList(documentType, conditions, order, rows, 0));
        String next = records.size() < limit ? null
                : ListCursor.after(order, records.get(records.size() - 1));
        return new ListCursor.Page<>(records, next);
    }

    /** A page of records in {@code order}, or newest first when it is null. */
    public List<T> getList(String documentType, List<FilterCriterion> filters,
            ListOrder order, int limit, int offset) {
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
        this.values.apply(definition, document, values);
        return document;
    }

    /**
     * {@link #hydrateDocument} for values someone sent: a field they sent empty stays empty, also when it would
     * otherwise be filled from a linked record.
     */
    public T applyInput(String documentType, T document, Map<String, Object> values) {
        hydrateDocument(documentType, document, values);
        fetchedValues.keepEmpty(resourceRegistry.getRequired(documentType), document, values);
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
            payload.put(field.fieldname(), values.serialize(field.options(), value));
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
        if (RateLimitedMethods.of(method) != null) {
            RateLimitedMethods.check(Baobab.limits(), method, null);
        }
        try {
            return method.invoke(this, doc, args);
        } catch (InvocationTargetException invocation) {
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
    public SortedMap<String, String> declaredMethods(String documentType) {
        SortedMap<String, String> methods = new TreeMap<>();
        for (Method method : ClassUtils.getUserClass(methodOwner(documentType)).getMethods()) {
            BaobabMethod annotation = method.getAnnotation(BaobabMethod.class);
            if (annotation != null) {
                methods.put(method.getName(), BaobabDocumentPermission.normalizeAction(annotation.permission()));
            }
        }
        return methods;
    }

    /** The methods marked {@code @BaobabMethod(assistant = true)}, by name, with the permission each needs. */
    public SortedMap<String, String> assistantMethods(String documentType) {
        SortedMap<String, String> methods = new TreeMap<>();
        for (Method method : ClassUtils.getUserClass(methodOwner(documentType)).getMethods()) {
            BaobabMethod annotation = method.getAnnotation(BaobabMethod.class);
            if (annotation != null && annotation.assistant()) {
                methods.put(method.getName(), BaobabDocumentPermission.normalizeAction(annotation.permission()));
            }
        }
        return methods;
    }

    /**
     * The document's own actions, offered when granting a role: those its {@code @BaobabMethod}s ask for, and
     * those declared for it with {@code @BaobabActions}, for code that checks them itself.
     */
    public SortedSet<String> declaredActions(String documentType) {
        SortedSet<String> actions = new TreeSet<>();
        declaredMethods(documentType).values().stream()
                .filter(permission -> !isStandardPermission(permission))
                .forEach(actions::add);
        DocumentService<? extends BaobabDocument> owner = methodOwner(documentType);
        BaobabActions declared = AnnotationUtils
                .findAnnotation(AopUtils.getTargetClass(owner),
                        BaobabActions.class);
        Stream.concat(
                        declared == null || !declared.document().isBlank() ? Stream.empty() : Arrays.stream(declared.value()),
                        serviceRegistry == null ? Stream.empty() : serviceRegistry.actionsDeclaredFor(documentType).stream())
                .map(BaobabDocumentPermission::normalizeAction)
                .filter(action -> !action.isEmpty() && !isStandardPermission(action))
                .forEach(actions::add);
        if (resourceRegistry.find(documentType).filter(BResourceDefinition::shareable).isPresent()) {
            actions.add(BaobabRecordAccess.SHARE);
        }
        if (resourceRegistry.find(documentType).filter(BResourceDefinition::submittable).isPresent()) {
            actions.add(BaobabFinalDocuments.SUBMIT);
            actions.add(BaobabFinalDocuments.CANCEL);
            actions.add(BaobabFinalDocuments.AMEND);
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
        for (Method method : ClassUtils.getUserClass(this).getMethods()) {
            if (method.getName().equals(methodName) && method.isAnnotationPresent(BaobabMethod.class)) {
                return method;
            }
        }
        throw new BaobabNotFoundException("Whitelisted method", methodName);
    }

    /** The tree service when this type is a tree kept in the framework's own tables; otherwise null. */
    private TreePaths trees(BResourceDefinition definition, T doc) {
        if (!definition.isTree() || treePaths == null || definition.virtualDocument() || definition.persistenceAdapter() != null
                || doc != null && doc.persistenceAdapterKey() != null && !doc.persistenceAdapterKey().isBlank()) {
            return null;
        }
        return treePaths.getIfAvailable();
    }

    private void announceChange(BResourceDefinition definition) {
        if (realtime != null && !definition.readOnly()) {
            realtime.ifAvailable(service -> service.changed(definition.resourceName()));
        }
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
        if (definition.trackChanges() || definition.submittable()) {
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
        if (!cachesDocuments() || !cacheable(definition) || documentCaches == null || objectMapper == null || key == null || key.isBlank()) {
            return Optional.empty();
        }
        Cache cache = documentCache(definition);
        return Optional.ofNullable(cache.get(documentCacheKey(documentType, key), String.class))
                .map(CachedCopy::json) // a deleted record's marker reads as nothing cached
                .map(snapshot -> deserializeCachedDocument(snapshot, documentType, cacheDocumentType()))
                .map(document -> {
                    document.setResourceType(documentType);
                    return document;
                });
    }

    /**
     * Records a persistence adapter serves are read fresh every time: they change outside this service (a run moves
     * on, a backup is removed at its destination) and the adapter may answer each person differently.
     */
    private static boolean cacheable(BResourceDefinition definition) {
        return !definition.virtualDocument() && (definition.persistenceAdapter() == null || definition.persistenceAdapter().isBlank());
    }

    private Cache documentCache(BResourceDefinition definition) {
        return definition.tenantScoped()
                ? documentCaches.workspace(BaobabConstants.CacheRegions.DOCUMENTS)
                : documentCaches.shared(BaobabConstants.CacheRegions.DOCUMENTS);
    }

    private void cacheDocument(BResourceDefinition definition, String documentType, T document) {
        if (!cachesDocuments() || !cacheable(definition) || documentCaches == null || objectMapper == null
                || document.getName() == null || document.getName().isBlank()) {
            return;
        }
        Cache cache = documentCache(definition);
        try {
            String snapshot = objectMapper.writeValueAsString(internalSnapshot(documentType, document));
            String name = document.getName();
            String id = document.getId() == null ? null : document.getId().toString();
            long version = document.getVersion() == null ? 0L : document.getVersion();
            CommittedEffects.run(() -> {
                // Only ever newer: a commit or read that finishes late never replaces a later version.
                CachedCopy.publish(cache, documentCacheKey(documentType, name), version, id, snapshot);
                if (id != null && !id.equals(name)) {
                    CachedCopy.publish(cache, documentCacheKey(documentType, id), version, id, snapshot);
                }
            });
        } catch (JacksonException exception) {
            log.debug("Failed to cache document snapshot for {}: {}", document.getName(), exception.getMessage());
        }
    }

    /**
     * Forgets the cached copy of one record, for code that changed its columns directly (such as a conditional claim
     * with {@code BaobabDB.updateIf}), so the next read sees the change. After commit when a transaction is open.
     */
    public void forgetCached(String documentType, String name) {
        BResourceDefinition definition = resourceRegistry.getRequired(documentType);
        if (documentCaches == null || name == null || name.isBlank()) return;
        Cache cache = documentCache(definition);
        CommittedEffects.run(() -> cache.evict(documentCacheKey(documentType, name)));
    }

    private void evictCachedDocument(BResourceDefinition definition, String documentType, T document) {
        if (documentCaches == null || document.getName() == null || document.getName().isBlank()) {
            return;
        }
        Cache cache = documentCache(definition);
        String name = document.getName();
        String id = document.getId() == null ? null : document.getId().toString();
        CommittedEffects.run(() -> {
            // A marker, not a plain evict: a late write of this record under these keys must not bring it back.
            CachedCopy.gone(cache, documentCacheKey(documentType, name), id);
            if (id != null && !id.equals(name)) {
                CachedCopy.gone(cache, documentCacheKey(documentType, id), id);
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
            Object value = values.read(doc, field);
            if (value instanceof String text && text.isBlank()) {
                // Blank is "no value": stored as NULL, which a unique index allows on many records.
                values.write(doc, field, null);
                continue;
            }
            if (value == null) continue;
            List<T> holders = resolvePersistenceAdapter(definition, doc).getList(definition, docClass,
                    List.of(new FilterCriterion(field.fieldname(), SqlFilterOperator.EQ, value)), 2, 0);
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
        int limit = BaobabGeneratorService.VARCHAR_LENGTH;
        for (BFieldDefinition field : definition.fields()) {
            if (field.storage() != FieldStorage.PHYSICAL) continue;
            BFieldType type = field.fieldtype();
            boolean varchar = type == null || type == BFieldType.DATA || type == BFieldType.SELECT
                    || (type == BFieldType.LINK && !values.isManagedLinkField(field));
            if (varchar && values.read(doc, field) instanceof String text && text.length() > limit) {
                throw new BaobabValidationException(field.label() + " can hold at most " + limit + " characters ("
                        + text.length() + " given).");
            }
        }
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
                values.set(doc, field, FieldDefaults.resolve(field));
            }
        }
    }

    @SuppressWarnings("unchecked")
    private T delegateSaveToTypedService(
            String documentType,
            T doc,
            DocumentService<? extends BaobabDocument> typedService) {
        BaobabDocument typedDocument = values.coerce(documentType, doc, typedService.getDocClass());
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
        BaobabDocument typedDocument = values.coerce(documentType, doc, typedService.getDocClass());
        ((DocumentService) typedService).delete(typedDocument);
    }

    private Object delegateMethodCall(
            String documentType,
            String methodName,
            T doc,
            Map<String, Object> args,
            DocumentService<? extends BaobabDocument> typedService) {
        BaobabDocument typedDocument = values.coerce(documentType, doc, typedService.getDocClass());
        return ((DocumentService) typedService).callWhitelistedMethod(methodName, typedDocument, args);
    }

    private boolean shouldDelegateToTypedService(DocumentService<? extends BaobabDocument> typedService, BaobabDocument doc) {
        return !typedService.getDocClass().isInstance(doc);
    }

    /**
     * A record as stored values (JSON), with its extension data, for framework code that must keep it for later, such
     * as a hook that waits as a background job. Not for responses: they go through field policies.
     */
    @SuppressWarnings("unchecked")
    public String storedSnapshot(String documentType, BaobabDocument document) {
        try {
            return objectMapper.writeValueAsString(internalSnapshot(documentType, (T) document));
        } catch (JacksonException failed) {
            throw new BaobabPersistenceException("Could not keep a copy of " + documentType + " " + document.getName(), failed);
        }
    }

    /** The record {@link #storedSnapshot} kept. */
    public BaobabDocument fromStoredSnapshot(String documentType, String snapshot) {
        BaobabDocument document = deserializeCachedDocument(snapshot, documentType, cacheDocumentType());
        document.setResourceType(documentType);
        return document;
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
        values.apply(resourceRegistry.getRequired(documentType), generic, internalSnapshot(documentType, (T) source));
        return generic;
    }

}
