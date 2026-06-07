package com.baobab.core.hooks;

import com.baobab.core.document.BaobabDocument;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Central runtime registry for document lifecycle hooks.
 */
public class HookManager {

    private final Map<String, List<DocumentHook>> handlers = new ConcurrentHashMap<>();
    private final Map<String, List<DocumentHook>> systemHandlers = new ConcurrentHashMap<>();

    public void register(String documentType, HookEvent event, DocumentHook handler) {
        handlers.computeIfAbsent(key(documentType, event), ignored -> new ArrayList<>()).add(handler);
    }

    public void registerSystemHook(HookEvent event, DocumentHook handler) {
        systemHandlers.computeIfAbsent(toCamelCase(event), ignored -> new ArrayList<>()).add(handler);
    }

    public void register(String documentType, HookEvent event, Consumer<Object> handler) {
        register(documentType, event, (document, context) -> handler.accept(document));
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private AsyncHookDispatcher asyncDispatcher;

    public void execute(String documentType, HookEvent event, BaobabDocument document, HookContext context) {
        String eventName = toCamelCase(event);
        List<DocumentHook> system = systemHandlers.get(eventName);
        List<DocumentHook> specific = handlers.get(key(documentType, event));

        if (event == HookEvent.AFTER_SAVE || event == HookEvent.AFTER_DELETE) {
            if (asyncDispatcher != null) {
                asyncDispatcher.dispatch(system, specific, document, context);
            } else {
                if (system != null)
                    system.forEach(handler -> handler.run(document, context));
                if (specific != null)
                    specific.forEach(handler -> handler.run(document, context));
            }
        } else {
            if (system != null)
                system.forEach(handler -> handler.run(document, context));
            if (specific != null)
                specific.forEach(handler -> handler.run(document, context));
        }
    }

    public void fire(String documentType, HookEvent event, BaobabDocument document, HookContext context) {
        if (context == null) {
            context = HookContext.fromTenantContext(Map.of("resource", documentType, "event", event.name()));
        }
        execute(documentType, event, document, context);
    }

    private String key(String documentType, HookEvent event) {
        return documentType + ":" + event.name();
    }

    private String toCamelCase(HookEvent event) {
        return switch (event) {
            case BEFORE_VALIDATE -> "beforeValidate";
            case BEFORE_SAVE -> "beforeSave";
            case AFTER_SAVE -> "afterSave";
            case BEFORE_DELETE -> "beforeDelete";
            case AFTER_DELETE -> "afterDelete";
        };
    }
}
