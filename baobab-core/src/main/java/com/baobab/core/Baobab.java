package com.baobab.core;

import com.baobab.core.hooks.HookManager;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.service.BaseDocumentService;
import com.baobab.core.context.BaobabLocal;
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
     * Usage: Baobab.db().sql("SELECT * FROM ...", List.of(), mode)
     */
    public static BaobabDB db() {
        return getInstance(BaobabDB.class);
    }

    /**
     * Access the default document lifecycle service.
     */
    public static BaseDocumentService service() {
        return getInstance(BaseDocumentService.class);
    }

    /**
     * Access the global metadata registry.
     */
    public static BResourceRegistry registry() {
        return getInstance(BResourceRegistry.class);
    }

    /**
     * Access the hook manager.
     */
    public static HookManager hooks() {
        return getInstance(HookManager.class);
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
     * Shortcut for raw SQL execution (internal superpower).
     */
    public static List<Map<String, Object>> sql(String query, List<?> params) {
        return db().sql(null, query, params, com.baobab.core.persistence.RawSqlMode.PRIVILEGED);
    }

    /**
     * Shortcut for finding a document by name.
     */
    public static Optional<com.baobab.core.document.BaseDocument> get(String doctype, String name) {
        return Optional.ofNullable(service().getDocument(doctype, name));
    }

    private static <T> T getInstance(Class<T> beanClass) {
        if (context == null) {
            throw new IllegalStateException("Baobab framework not initialized. Ensure Spring application is running.");
        }
        return context.getBean(beanClass);
    }
}
