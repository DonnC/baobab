package com.baobab.core.registry;

import org.springframework.stereotype.Component;
import jakarta.annotation.PostConstruct;

/**
 * Static provider for DocumentServiceRegistry.
 */
@Component
public class DocumentServiceProvider {

    private static DocumentServiceRegistry STATIC_REGISTRY;
    private final DocumentServiceRegistry registry;

    public DocumentServiceProvider(DocumentServiceRegistry registry) {
        this.registry = registry;
    }

    @PostConstruct
    void init() {
        STATIC_REGISTRY = this.registry;
    }

    public static DocumentServiceRegistry registry() {
        if (STATIC_REGISTRY == null) {
            throw new IllegalStateException("DocumentServiceRegistry not initialized. Is the Spring context active?");
        }
        return STATIC_REGISTRY;
    }
}
