package com.baobab.core.metadata;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

public class InMemoryBResourceRegistry implements BResourceRegistry {

    private final Map<String, BResourceDefinition> definitions = new ConcurrentHashMap<>();

    @Override
    public void register(BResourceDefinition definition) {
        definitions.put(definition.resourceName(), definition);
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

