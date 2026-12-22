package com.baobab.core.metadata;

import com.baobab.core.exception.BaobabNotFoundException;

import java.util.Collection;
import java.util.Optional;

public interface BResourceRegistry {

    void register(BResourceDefinition definition);

    void unregister(String resourceName);

    /**
     * Records every change and every view of a document type, whatever its own settings say, now and each time it is
     * registered again, such as after a design change. A workflow does this for the document it governs, so its
     * journey always has the field history and views beside it.
     */
    default void requireTracking(String resourceName) {
    }

    Optional<BResourceDefinition> find(String resourceName);

    Collection<BResourceDefinition> listAll();

    default BResourceDefinition getRequired(String resourceName) {
        return find(resourceName)
                .orElseThrow(() -> new BaobabNotFoundException("Resource", resourceName));
    }
}
