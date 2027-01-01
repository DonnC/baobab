package com.baobab.core.registry;

import com.baobab.core.controller.BaobabActions;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.service.DocumentService;
import com.baobab.core.service.GenericDocumentService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationContextAware;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Central registry for document services.
 */
@Slf4j
@Component
public class DocumentServiceRegistry implements ApplicationContextAware, SmartInitializingSingleton {

    private final Map<Class<? extends BaobabDocument>, DocumentService<?>> services = new ConcurrentHashMap<>();
    /** Document class simple name to its service, so a lookup by name is one map read, not a scan. */
    private final Map<String, DocumentService<?>> byName = new ConcurrentHashMap<>();
    private ApplicationContext context;
    private volatile Map<String, Set<String>> namedActions;

    public <T extends BaobabDocument> void registerService(Class<T> docClass, DocumentService<T> service) {
        services.put(docClass, service);
        DocumentService<?> before = byName.put(docClass.getSimpleName(), service);
        if (before != null && before.getDocClass() != docClass)
            log.warn("Two document classes are named {}: {} and {}. Lookups by name get the second; rename one.",
                    docClass.getSimpleName(), before.getDocClass().getName(), docClass.getName());
        log.debug("DocumentServiceRegistry: registered service {} => {}",
                docClass.getSimpleName(), service.getClass().getSimpleName());
    }

    @SuppressWarnings("unchecked")
    public <T extends BaobabDocument> Optional<DocumentService<T>> getService(Class<T> docClass) {
        return Optional.ofNullable((DocumentService<T>) services.get(docClass));
    }

    /**
     * The service for a document type by name: its own service, or, for a defined type without one (most core
     * documents, and documents made in Desk), the generic service every untyped document uses. Empty for a name no
     * document type has.
     */
    public Optional<DocumentService<? extends BaobabDocument>> getServiceByName(String docSimpleName) {
        if (docSimpleName == null) return Optional.empty();
        DocumentService<?> own = byName.get(docSimpleName);
        if (own != null) return Optional.of((DocumentService<? extends BaobabDocument>) own);
        if (context == null || context.getBeanProvider(BResourceRegistry.class).getIfAvailable() == null
                || context.getBean(BResourceRegistry.class).find(docSimpleName).isEmpty()) return Optional.empty();
        return Optional.ofNullable(context.getBeanProvider(GenericDocumentService.class).getIfAvailable());
    }

    /**
     * Services register themselves while Spring builds them, before Spring wraps them for transactions. Once every
     * bean exists, the registry swaps in the beans Spring hands out, so {@code Baobab.service(...)} and named lookups
     * get the same transactional service as injection does.
     */
    @Override
    @SuppressWarnings({"unchecked", "rawtypes"})
    public void afterSingletonsInstantiated() {
        if (context == null) return;
        for (DocumentService service : context.getBeansOfType(DocumentService.class).values()) {
            Class<? extends BaobabDocument> docClass = service.getDocClass();
            if (docClass == null || !services.containsKey(docClass)) continue;
            DocumentService<?> registered = services.get(docClass);
            if (registered != service && AopUtils.getTargetClass(service).isInstance(registered)) {
                services.put(docClass, service);
                byName.put(docClass.getSimpleName(), service);
            }
        }
    }

    @Override
    public void setApplicationContext(ApplicationContext applicationContext) {
        this.context = applicationContext;
    }

    /** The actions beans declare for a document they name: {@code @BaobabActions(document = "AutomationRun", value = ...)}. */
    public Set<String> actionsDeclaredFor(String documentType) {
        if (namedActions == null && context != null) {
            Map<String, Set<String>> found = new HashMap<>();
            for (String bean : context.getBeanNamesForAnnotation(BaobabActions.class)) {
                BaobabActions declared = context.findAnnotationOnBean(bean, BaobabActions.class);
                if (declared != null && !declared.document().isBlank()) {
                    found.computeIfAbsent(declared.document(), ignored -> new TreeSet<>()).addAll(List.of(declared.value()));
                }
            }
            namedActions = found;
        }
        return namedActions == null ? Set.of() : namedActions.getOrDefault(documentType, Set.of());
    }
}
