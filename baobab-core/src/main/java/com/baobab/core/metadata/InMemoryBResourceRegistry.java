package com.baobab.core.metadata;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

public class InMemoryBResourceRegistry implements BResourceRegistry {

    private final Map<String, BResourceDefinition> definitions = new ConcurrentHashMap<>();
    private final java.util.Set<String> tracked = java.util.concurrent.ConcurrentHashMap.newKeySet();

    @Override
    public void register(BResourceDefinition definition) {
        definitions.put(definition.resourceName(), tracked.contains(definition.resourceName()) ? definition.withTracking() : definition);
    }

    @Override
    public void requireTracking(String resourceName) {
        tracked.add(resourceName);
        definitions.computeIfPresent(resourceName, (name, definition) -> definition.withTracking());
    }

    @Override
    public void unregister(String resourceName) {
        definitions.remove(resourceName);
    }

    @Override
    public Optional<BResourceDefinition> find(String resourceName) {
        return Optional.ofNullable(definitions.get(resourceName));
    }

    @Override
    public Collection<BResourceDefinition> listAll() {
        return definitions.values();
    }
}
