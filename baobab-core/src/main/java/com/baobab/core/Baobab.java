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
import org.springframework.beans.BeansException;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationContextAware;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Superpowered singleton access point for the Baobab framework,
 * styled after the 'frappe' object for ultimate developer productivity.
 *
 * Usage: Baobab.db().sql(...) | Baobab.get("Task", "TASK-001") |
 * Baobab.user().getUserId()
 */
@Component
public class Baobab implements ApplicationContextAware {

    private static ApplicationContext context;

    @Override
    public void setApplicationContext(ApplicationContext applicationContext) throws BeansException {
        Baobab.context = applicationContext;
    }

    /**
     * Access the superpowered database gateway.
     * Optional raw SQL with RawSqlMode.PRIVILEGED or TENANT_SCOPED.
     */
    public static BaobabDB db() {
        return getInstance(BaobabDB.class);
    }

    /**
     * Access the generic document lifecycle service.
     * For type-safe access, use the document's service directly via
     * DocumentServiceProvider.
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
     * Shortcut for raw SQL execution (internal superpower, PRIVILEGED mode - bypass
     * tenant scope).
     * Use with extreme caution.
     */
    public static List<Map<String, Object>> sql(String query, List<?> params) {
        return db().sql(null, query, params, com.baobab.core.persistence.RawSqlMode.PRIVILEGED);
    }

    /**
     * Shortcut for finding a document by documentType and name.
     * Returns Optional.empty() if document not found.
     */
    public static Optional<BaobabDocument> get(String documentType, String name) {
        return DocumentServiceProvider.registry()
                .getServiceByName(documentType)
                .flatMap(svc -> svc.getDocument(documentType, name));
    }

    private static <T> T getInstance(Class<T> beanClass) {
        if (context == null) {
            throw new IllegalStateException("Baobab framework not initialized. Ensure Spring application is running.");
        }
        return context.getBean(beanClass);
    }
}
