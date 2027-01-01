package com.baobab.core.registry;

import java.util.Deque;
import java.util.concurrent.ConcurrentLinkedDeque;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationListener;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.stereotype.Component;
import jakarta.annotation.PostConstruct;

/**
 * Static provider for DocumentServiceRegistry. It answers with the registry of the newest context still open, so code
 * never reaches the services of a context that has closed (tests may hold several contexts).
 */
@Component
public class DocumentServiceProvider implements DisposableBean,
        ApplicationListener<ContextClosedEvent> {

    private static final Deque<DocumentServiceRegistry> OPEN = new ConcurrentLinkedDeque<>();
    private final DocumentServiceRegistry registry;
    private final ApplicationContext context;

    public DocumentServiceProvider(DocumentServiceRegistry registry, ApplicationContext context) {
        this.registry = registry;
        this.context = context;
    }

    @PostConstruct
    void init() {
        OPEN.push(registry);
    }

    /** Leaves as soon as the context starts closing, before its beans are destroyed. */
    @Override
    public void onApplicationEvent(ContextClosedEvent event) {
        if (event.getApplicationContext() == context) destroy();
    }

    @Override
    public void destroy() {
        OPEN.remove(registry);
    }

    public static DocumentServiceRegistry registry() {
        DocumentServiceRegistry current = OPEN.peekFirst();
        if (current == null) {
            throw new IllegalStateException("DocumentServiceRegistry not initialized. Is the Spring context active?");
        }
        return current;
    }
}
