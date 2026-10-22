package com.baobab.core.registry;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.service.DocumentService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Central registry for document services.
 */
@Slf4j
@Component
public class DocumentServiceRegistry {

    private final Map<Class<? extends BaobabDocument>, DocumentService<?>> services = new ConcurrentHashMap<>();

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
}
