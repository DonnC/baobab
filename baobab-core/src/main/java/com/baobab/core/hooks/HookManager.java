package com.baobab.core.hooks;

import com.baobab.core.document.Document;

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

    public void execute(String documentType, HookEvent event, Document document, HookContext context) {
        // Run system hooks first
        String eventName = toCamelCase(event);
        systemHandlers.getOrDefault(eventName, List.of()).forEach(handler -> handler.run(document, context));

        // Run specific hooks
        handlers.getOrDefault(key(documentType, event), List.of()).forEach(handler -> handler.run(document, context));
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
