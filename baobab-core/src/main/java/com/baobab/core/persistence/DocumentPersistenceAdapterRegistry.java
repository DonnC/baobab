package com.baobab.core.persistence;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

public class DocumentPersistenceAdapterRegistry {

    private final Map<String, DocumentPersistenceAdapter> adapters = new ConcurrentHashMap<>();

    public DocumentPersistenceAdapterRegistry(List<DocumentPersistenceAdapter> adapters) {
        if (adapters != null) {
            adapters.forEach(adapter -> this.adapters.put(adapter.key(), adapter));
        }
    }

    public Optional<DocumentPersistenceAdapter> find(String key) {
        if (key == null || key.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(adapters.get(key));
    }
}
