package com.baobab.core.registry;

import com.baobab.core.controller.BaobabActions;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.service.DocumentService;
import lombok.extern.slf4j.Slf4j;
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
public class DocumentServiceRegistry implements ApplicationContextAware {

    private final Map<Class<? extends BaobabDocument>, DocumentService<?>> services = new ConcurrentHashMap<>();
    private ApplicationContext context;
    private volatile Map<String, Set<String>> namedActions;

    public <T extends BaobabDocument> void registerService(Class<T> docClass, DocumentService<T> service) {
        services.put(docClass, service);
        log.debug("DocumentServiceRegistry: registered service {} => {}",
                docClass.getSimpleName(), service.getClass().getSimpleName());
    }

    @SuppressWarnings("unchecked")
    public <T extends BaobabDocument> Optional<DocumentService<T>> getService(Class<T> docClass) {
        return Optional.ofNullable((DocumentService<T>) services.get(docClass));
    }

    public Optional<DocumentService<? extends BaobabDocument>> getServiceByName(String docSimpleName) {
        return services.entrySet().stream()
                .filter(e -> e.getKey().getSimpleName().equals(docSimpleName))
                .findAny()
                .map(e -> (DocumentService<? extends BaobabDocument>) e.getValue());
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
