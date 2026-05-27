package com.baobab.core.metadata;

import java.util.Collection;
import java.util.Optional;

public interface BResourceRegistry {

    void register(BResourceDefinition definition);

    Optional<BResourceDefinition> find(String resourceName);

    Collection<BResourceDefinition> listAll();

    default BResourceDefinition getRequired(String resourceName) {
        return find(resourceName)
                .orElseThrow(() -> new IllegalArgumentException("Unknown resource: " + resourceName));
    }
}

