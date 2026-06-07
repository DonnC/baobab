package com.baobab.core.service;

import com.baobab.core.controller.BaobabMethod;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.hooks.HookContext;
import com.baobab.core.hooks.HookEvent;
import com.baobab.core.hooks.HookManager;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.registry.DocumentServiceRegistry;
import com.baobab.core.utils.BaobabConstants;
import jakarta.annotation.PostConstruct;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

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
        String docType = docClass.getSimpleName();
        T oldDoc = loadExistingDocumentForHooks(docType, doc);
        HookContext lifecycleContext = buildHookContext(docType, doc, oldDoc);

        beforeValidate(doc);
        fireHook(docType, HookEvent.BEFORE_VALIDATE, doc, lifecycleContext);

        validate(doc);

        beforeSave(doc);
        fireHook(docType, HookEvent.BEFORE_SAVE, doc, lifecycleContext);

        T saved = (T) baobabDB.save(resourceRegistry.getRequired(docType), doc);

        afterSave(saved);
        fireHook(docType, HookEvent.AFTER_SAVE, saved, lifecycleContext);

        return saved;
    }

    @Transactional
    public T insert(String documentType, T doc) {
        return save(doc);
    }

    @Transactional
    public void delete(T doc) {
        String docType = docClass.getSimpleName();
        T oldDoc = loadExistingDocumentForHooks(docType, doc);
        HookContext lifecycleContext = buildHookContext(docType, doc, oldDoc);
        beforeDelete(doc);
        fireHook(docType, HookEvent.BEFORE_DELETE, doc, lifecycleContext);

        baobabDB.delete(resourceRegistry.getRequired(docType), doc.getName());

        afterDelete(doc);
        fireHook(docType, HookEvent.AFTER_DELETE, doc, lifecycleContext);
    }

    @Transactional(readOnly = true)
    @SuppressWarnings("unchecked")
    public List<T> getList(String documentType, List<FilterCriterion> filters, int limit, int offset) {
        if (docClass != BaobabDocument.class && docClass.getSimpleName().equals(documentType)) {
            return baobabDB.getList(docClass, filters, limit, offset);
        }
        if (serviceRegistry != null) {
            var service = serviceRegistry.getServiceByName(documentType);
            if (service.isPresent() && service.get().getDocClass() != BaobabDocument.class) {
                return (List<T>) service.get().getList(documentType, filters, limit, offset);
            }
        }
        BResourceDefinition def = resourceRegistry.getRequired(documentType);
        return (List<T>) baobabDB.getList(def, filters, limit, offset);
    }

    @Transactional(readOnly = true)
    @SuppressWarnings("unchecked")
    public Optional<T> getDocument(String documentType, String name) {
        if (docClass != BaobabDocument.class && docClass.getSimpleName().equals(documentType)) {
            return Optional.ofNullable(baobabDB.get(docClass, name));
        }
        if (serviceRegistry != null) {
            var service = serviceRegistry.getServiceByName(documentType);
            if (service.isPresent() && service.get().getDocClass() != BaobabDocument.class) {
                return (Optional<T>) service.get().getDocument(documentType, name);
            }
        }
        BResourceDefinition def = resourceRegistry.getRequired(documentType);
        return (Optional<T>) baobabDB.getDocument(def, name);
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

    private T loadExistingDocumentForHooks(String docType, T doc) {
        if (doc.getName() == null || doc.getName().isBlank()) {
            return null;
        }
        return getDocument(docType, doc.getName()).orElse(null);
    }
}
