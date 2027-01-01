package com.baobab.core.metadata;

import com.baobab.core.exception.BaobabNotFoundException;

import java.util.Collection;
import java.util.Optional;
import java.util.function.UnaryOperator;

public interface BResourceRegistry {

    /**
     * Adds or refreshes a document type. A name is owned by one app: registering it again from another app is
     * refused with a {@link com.baobab.core.exception.BaobabConfigurationException} naming both, instead of one app
     * silently replacing the other's type. Refreshing from the same app, and customizations, are unaffected.
     */
    void register(BResourceDefinition definition);

    /** The app that already owns {@code resourceName}, when it differs from {@code module}. */
    default Optional<String> otherOwner(String resourceName, String module) {
        return find(resourceName).map(BResourceDefinition::module)
                .filter(owner -> owner != null && !owner.isBlank() && module != null && !module.isBlank() && !owner.equalsIgnoreCase(module));
    }

    void unregister(String resourceName);

    /**
     * Applies {@code rule} to a document type's definition now and each time it is registered again, such as after a
     * design change. The framework uses it for what a document must have whatever its own file says: a workflow adds
     * its state field and turns on change and view tracking.
     */
    default void require(String resourceName, UnaryOperator<BResourceDefinition> rule) {
    }

    /** Records every change and every view of a document type, whatever its own settings say. */
    default void requireTracking(String resourceName) {
        require(resourceName, BResourceDefinition::withTracking);
    }

    /** Whether some document type keeps rows of {@code resourceName} in a table field: those rows belong to their record. */
    default boolean isTableRows(String resourceName) {
        return listAll().stream().flatMap(definition -> definition.fields().stream())
                .anyMatch(field -> field.fieldtype() == BFieldType.TABLE && field.options() != null && resourceName.equals(field.options().trim()));
    }
    Optional<BResourceDefinition> find(String resourceName);

    Collection<BResourceDefinition> listAll();

    default BResourceDefinition getRequired(String resourceName) {
        return find(resourceName)
                .orElseThrow(() -> new BaobabNotFoundException("Resource", resourceName));
    }
}
