package com.baobab.core.metadata;

import com.baobab.core.exception.BaobabNotFoundException;

import java.util.Collection;
import java.util.Optional;

public interface BResourceRegistry {

    void register(BResourceDefinition definition);

    void unregister(String resourceName);

    Optional<BResourceDefinition> find(String resourceName);

    Collection<BResourceDefinition> listAll();

    default BResourceDefinition getRequired(String resourceName) {
        return find(resourceName)
                .orElseThrow(() -> new BaobabNotFoundException("Resource", resourceName));
    }
}
