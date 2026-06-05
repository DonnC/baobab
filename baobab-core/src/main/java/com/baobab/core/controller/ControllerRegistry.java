package com.baobab.core.controller;

import com.baobab.core.document.Document;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class ControllerRegistry {

    private final Map<String, BaobabDocumentController<? extends Document>> controllers = new ConcurrentHashMap<>();

    public void register(String documentType, BaobabDocumentController<? extends Document> controller) {
        controllers.put(documentType, controller);
    }

    @SuppressWarnings("unchecked")
    public <T extends Document> BaobabDocumentController<T> getController(String documentType) {
        return (BaobabDocumentController<T>) controllers.get(documentType);
    }
}
