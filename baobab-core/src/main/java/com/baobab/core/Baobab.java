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
public class Baobab implements ApplicationContextAware {

    private static ApplicationContext context;

    @Override
    public void setApplicationContext(ApplicationContext applicationContext) throws BeansException {
        Baobab.context = applicationContext;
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
