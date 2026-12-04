package com.baobab.core;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.hooks.HookManager;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.registry.DocumentServiceProvider;
import com.baobab.core.registry.DocumentServiceRegistry;
import com.baobab.core.service.DocumentService;
import com.baobab.core.context.BaobabLocal;
import com.baobab.core.cache.BaobabCacheManager;
import com.baobab.core.metrics.BaobabMetrics;
import com.baobab.core.realtime.RealtimeService;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.security.BaobabRecordScope;
import com.baobab.core.security.BaobabRecordScopes;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.core.security.TenantContext;
import org.springframework.beans.BeansException;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationContextAware;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Static access point to the framework's services from app code.
 *
 * Usage: Baobab.db().sql(...) | Baobab.get("Task", "TASK-001") |
 * Baobab.user().getUserEmail()
 */
@Component
public class Baobab implements ApplicationContextAware, org.springframework.beans.factory.DisposableBean {

    /**
     * Open application contexts, newest first. An application has one; tests may hold several, and when one
     * closes, static calls must fall back to a context that is still open rather than to the closed one.
     */
    private static final java.util.Deque<ApplicationContext> CONTEXTS = new java.util.concurrent.ConcurrentLinkedDeque<>();
    private static volatile ApplicationContext context;
    private ApplicationContext own;

    @Override
    public void setApplicationContext(ApplicationContext applicationContext) throws BeansException {
        own = applicationContext;
        CONTEXTS.push(applicationContext);
        Baobab.context = applicationContext;
    }

    @Override
    public void destroy() {
        CONTEXTS.remove(own);
        Baobab.context = CONTEXTS.peekFirst();
    }

    /**
     * The database gateway. Raw SQL through it is read-only and takes an explicit
     * RawSqlMode; prefer {@link #sql(String, List)} for tenant-scoped reports.
     */
    public static BaobabDB db() {
        return getInstance(BaobabDB.class);
    }

    /**
     * The document lifecycle service: hooks, validation and history apply, permissions do not.
     * It trusts its caller, so check {@link #requirePermission(String, String)} before acting
     * on a request's behalf.
     */
    public static <T extends BaobabDocument> DocumentService<T> service(Class<T> docClass) {
        return DocumentServiceProvider.registry()
                .getService(docClass)
                .orElseThrow(() -> new IllegalStateException("No service registered for: " + docClass.getSimpleName()));
    }

    /**
     * Access the document service registry directly for dynamic dispatch.
     */
    public static DocumentServiceRegistry registry() {
        return getInstance(DocumentServiceRegistry.class);
    }

    /**
     * Access the global metadata registry.
     */
    public static BResourceRegistry meta() {
        return getInstance(BResourceRegistry.class);
    }

    /**
     * Access the hook manager.
     */
    public static HookManager hooks() {
        return getInstance(HookManager.class);
    }

    public static BaobabCacheManager cache() {
        return getInstance(BaobabCacheManager.class);
    }

    public static BaobabMetrics metrics() {
        return getInstance(BaobabMetrics.class);
    }

    public static RealtimeService realtime() {
        return getInstance(RealtimeService.class);
    }

    /**
     * Get the current authenticated user context.
     */
    public static BaobabLocal.Context user() {
        return BaobabLocal.get();
    }

    /**
     * Get the current active tenant ID.
     */
    public static String tenant() {
        return BaobabLocal.get().getTenantId();
    }

    /**
     * Read-only SQL limited to the current tenant. The query must select {@code tenant_id};
     * rows of other tenants are dropped. Each joined tenant-owned table needs its own
     * {@code tenant_id = ?} condition, because only the outer result is filtered.
     */
    public static List<Map<String, Object>> sql(String query, List<?> params) {
        return db().sql(null, query, params, com.baobab.core.persistence.RawSqlMode.TENANT_SCOPED);
    }

    /** Read-only SQL across every tenant, for framework and operator work. Never pass it user input. */
    public static List<Map<String, Object>> sqlAcrossTenants(String query, List<?> params) {
        return db().sql(null, query, params, com.baobab.core.persistence.RawSqlMode.PRIVILEGED);
    }

    /**
     * Reads a document as the current user: empty when it does not exist or is outside their
     * record scope ({@link BaobabRecordScope}), and
     * {@link BaobabPermissionDeniedException} when the user may not read it. Wrap trusted
     * work in {@link #asSystem(Supplier)}; services from {@link #service(Class)} never check.
     */
    public static Optional<BaobabDocument> get(String documentType, String name) {
        requirePermission(documentType, "READ");
        List<FilterCriterion> scope = getInstance(BaobabRecordScopes.class).conditions(documentType);
        return DocumentServiceProvider.registry()
                .getServiceByName(documentType)
                .filter(svc -> scope.isEmpty() || !svc.getList(documentType, withName(scope, name), 1, 0).isEmpty())
                .flatMap(svc -> svc.getDocument(documentType, name));
    }

    /**
     * Lists documents as the current user: READ permission required, record scopes applied, equality filters on
     * {@code equals}. Use it when an app works with another app's documents without depending on its classes.
     */
    public static List<BaobabDocument> list(String documentType, Map<String, Object> equals, int limit) {
        requirePermission(documentType, "READ");
        List<FilterCriterion> filters = new java.util.ArrayList<>(getInstance(BaobabRecordScopes.class).conditions(documentType));
        equals.forEach((field, value) -> filters.add(new FilterCriterion(field, SqlFilterOperator.EQ, value)));
        return untyped(documentType).getList(documentType, filters, limit, 0);
    }

    /**
     * Creates a document as the current user: CREATE permission required, and the document's own service, hooks
     * and validation run as for any save.
     */
    public static BaobabDocument create(String documentType, Map<String, Object> values) {
        requirePermission(documentType, "CREATE");
        DocumentService<BaobabDocument> service = untyped(documentType);
        BaobabDocument document;
        try {
            // The document's own class when it has one, so its service, hooks and validation see what they expect.
            document = service.getDocClass() == BaobabDocument.class ? new com.baobab.core.document.GenericDocument()
                    : service.getDocClass().getDeclaredConstructor().newInstance();
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Cannot create a " + documentType, failure);
        }
        document.setResourceType(documentType);
        return service.insert(documentType, service.hydrateDocument(documentType, document, values));
    }

    @SuppressWarnings("unchecked")
    private static DocumentService<BaobabDocument> untyped(String documentType) {
        return (DocumentService<BaobabDocument>) DocumentServiceProvider.registry().getServiceByName(documentType)
                .orElseThrow(() -> new IllegalArgumentException("No document type " + documentType));
    }

    private static List<FilterCriterion> withName(List<FilterCriterion> scope, String name) {
        List<FilterCriterion> lookup = new java.util.ArrayList<>(scope);
        lookup.add(new FilterCriterion(BaobabConstants.FIELD_NAME, SqlFilterOperator.EQ, name));
        return lookup;
    }

    /** Whether the current user may perform {@code action} (READ, CREATE, WRITE, DELETE, DESIGN) on the document. */
    public static boolean can(String documentType, String action) {
        return getInstance(BaobabSecurityService.class).hasDocumentPermission(documentType, action);
    }

    /** Throws {@link BaobabPermissionDeniedException} (403) unless the current user may perform {@code action}. */
    public static void requirePermission(String documentType, String action) {
        if (!can(documentType, action)) {
            throw new BaobabPermissionDeniedException("Not permitted to " + action.toLowerCase(java.util.Locale.ROOT)
                    + " " + documentType);
        }
    }

    /** Runs {@code work} as the framework in the current tenant, with every permission check passing. */
    public static <T> T asSystem(Supplier<T> work) {
        return TenantContext.callAs(TenantContext.system(TenantContext.requireTenantId()), work);
    }

    private static <T> T getInstance(Class<T> beanClass) {
        if (context == null) {
            throw new IllegalStateException("Baobab framework not initialized. Ensure Spring application is running.");
        }
        return context.getBean(beanClass);
    }
}
