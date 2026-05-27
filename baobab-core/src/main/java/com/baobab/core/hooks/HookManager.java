package com.baobab.core.hooks;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

public class HookManager {

    private final Map<String, List<Consumer<Object>>> handlers = new ConcurrentHashMap<>();

    public void register(String doctype, HookEvent event, Consumer<Object> handler) {
        handlers.computeIfAbsent(key(doctype, event), ignored -> new ArrayList<>()).add(handler);
    }

    public void execute(String doctype, HookEvent event, Object document) {
        handlers.getOrDefault(key(doctype, event), List.of()).forEach(handler -> handler.accept(document));
    }

    private String key(String doctype, HookEvent event) {
        return doctype + ":" + event.name();
    }
}

