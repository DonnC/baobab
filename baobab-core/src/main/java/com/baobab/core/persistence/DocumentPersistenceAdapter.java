package com.baobab.core.persistence;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.metadata.BResourceDefinition;

import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;

public interface DocumentPersistenceAdapter {

    String key();

    <T extends BaobabDocument> T save(BResourceDefinition definition, Class<T> documentClass, T document);

    <T extends BaobabDocument> Optional<T> getDocument(BResourceDefinition definition, Class<T> documentClass, String name);

    <T extends BaobabDocument> Optional<T> findById(BResourceDefinition definition, Class<T> documentClass, UUID id);

    <T extends BaobabDocument> List<T> getList(
            BResourceDefinition definition,
            Class<T> documentClass,
            List<FilterCriterion> filters,
            int limit,
            int offset);

    /** A page in {@code order}. Stores that cannot sort ignore the order and keep their own. */
    default <T extends BaobabDocument> List<T> getList(
            BResourceDefinition definition,
            Class<T> documentClass,
            List<FilterCriterion> filters,
            ListOrder order,
            int limit,
            int offset) {
        return getList(definition, documentClass, filters, limit, offset);
    }

    void delete(BResourceDefinition definition, Class<? extends BaobabDocument> documentClass, String name);

    /** How many records match, when the store can say cheaply; empty when it cannot. */
    default OptionalLong count(BResourceDefinition definition, List<FilterCriterion> filters) {
        return OptionalLong.empty();
    }

    /** How many records match, counting no further than {@code cap}; stores that cannot stop early count them all. */
    default OptionalLong countUpTo(BResourceDefinition definition, List<FilterCriterion> filters, int cap) {
        return count(definition, filters);
    }
}
