package com.baobab.core.hooks;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.utils.BaobabConstants;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * Central runtime registry for document lifecycle hooks.
 */
@Slf4j
public class HookManager {

    private final Map<String, List<HookRegistration>> handlers = new ConcurrentHashMap<>();
    private final Map<HookEvent, List<HookRegistration>> systemHandlers = new ConcurrentHashMap<>();
    private final AsyncHookDispatcher asyncDispatcher;

    public HookManager() {
        this(null);
    }

    public HookManager(AsyncHookDispatcher asyncDispatcher) {
        this.asyncDispatcher = asyncDispatcher;
    }

    public void register(String documentType, HookEvent event, DocumentHook handler) {
        register(documentType, event, HookExecutionMode.SYNC, handler, documentType + "." + event.name());
    }

    public void registerAsync(String documentType, HookEvent event, DocumentHook handler) {
        register(documentType, event, HookExecutionMode.ASYNC, handler, documentType + "." + event.name());
    }

    public void register(String documentType, HookEvent event, Consumer<Object> handler) {
        register(documentType, event, (document, context) -> handler.accept(document));
    }

    public void registerSystemHook(HookEvent event, DocumentHook handler) {
        registerSystemHook(event, HookExecutionMode.SYNC, handler, "system." + event.name());
    }

    public void registerSystemAsyncHook(HookEvent event, DocumentHook handler) {
        registerSystemHook(event, HookExecutionMode.ASYNC, handler, "system." + event.name());
    }

    public void execute(String documentType, HookEvent event, BaobabDocument document, HookContext context) {
        HookContext resolvedContext = ensureContext(documentType, event, document, context);
        List<HookRegistration> registrations = registrationsFor(documentType, event);
        List<HookRegistration> asyncRegistrations = new ArrayList<>();

        for (HookRegistration registration : registrations) {
            if (registration.executionMode() == HookExecutionMode.ASYNC) {
                asyncRegistrations.add(registration);
                continue;
            }
            invokeSyncRegistration(registration, document, resolvedContext);
        }

        if (asyncDispatcher != null) {
            asyncDispatcher.dispatch(asyncRegistrations, document, resolvedContext);
            return;
        }

        for (HookRegistration registration : asyncRegistrations) {
            try {
                registration.handler().run(document, resolvedContext);
            } catch (Exception exception) {
                log.warn(
                        "Async hook [{}] failed for {}/{} without dispatcher: {}",
                        registration.description(),
                        documentType,
                        event,
                        exception.getMessage(),
                        exception);
            }
        }
    }

    public void fire(String documentType, HookEvent event, BaobabDocument document, HookContext context) {
        execute(documentType, event, document, context);
    }

    private void register(
            String documentType,
            HookEvent event,
            HookExecutionMode executionMode,
            DocumentHook handler,
            String description) {
        validateExecutionMode(event, executionMode);
        handlers.computeIfAbsent(key(documentType, event), ignored -> new CopyOnWriteArrayList<>())
                .add(new HookRegistration(documentType, event, executionMode, handler, description));
    }

    private void registerSystemHook(
            HookEvent event,
            HookExecutionMode executionMode,
            DocumentHook handler,
            String description) {
        validateExecutionMode(event, executionMode);
        systemHandlers.computeIfAbsent(event, ignored -> new CopyOnWriteArrayList<>())
                .add(new HookRegistration("*", event, executionMode, handler, description));
    }

    private HookContext ensureContext(
            String documentType,
            HookEvent event,
            BaobabDocument document,
            HookContext context) {
        if (context != null) {
            return context.event() == event ? context : context.forEvent(event);
        }
        return HookContext.fromTenantContext(
                document,
                null,
                event,
                Map.of(
                        BaobabConstants.Metadata.DOCUMENT_TYPE, documentType,
                        BaobabConstants.Metadata.EVENT, event.name()));
    }

    private List<HookRegistration> registrationsFor(String documentType, HookEvent event) {
        List<HookRegistration> registrations = new ArrayList<>();
        List<HookRegistration> system = systemHandlers.get(event);
        if (system != null) {
            registrations.addAll(system);
        }
        List<HookRegistration> specific = handlers.get(key(documentType, event));
        if (specific != null) {
            registrations.addAll(specific);
        }
        return registrations;
    }

    private void invokeSyncRegistration(HookRegistration registration, BaobabDocument document, HookContext context) {
        try {
            registration.handler().run(document, context);
        } catch (Exception exception) {
            throw new HookExecutionException(
                    "Failed to execute hook [" + registration.description() + "] for "
                            + registration.resource() + "/" + registration.event(),
                    exception);
        }
    }

    private String key(String documentType, HookEvent event) {
        return documentType + ":" + event.name();
    }

    private void validateExecutionMode(HookEvent event, HookExecutionMode executionMode) {
        if (executionMode == HookExecutionMode.ASYNC && switch (event) {
            case BEFORE_VALIDATE, BEFORE_SAVE, BEFORE_DELETE -> true;
            case AFTER_SAVE, AFTER_DELETE -> false;
        }) {
            throw new IllegalArgumentException("Async hooks are only supported for AFTER_* lifecycle events");
        }
    }
}
