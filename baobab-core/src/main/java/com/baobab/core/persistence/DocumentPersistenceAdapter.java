package com.baobab.core.persistence;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.metadata.BResourceDefinition;

import java.util.List;
import java.util.Optional;

public interface DocumentPersistenceAdapter {

    String key();

    <T extends BaobabDocument> T save(BResourceDefinition definition, Class<T> documentClass, T document);

    <T extends BaobabDocument> Optional<T> getDocument(BResourceDefinition definition, Class<T> documentClass, String name);

    <T extends BaobabDocument> List<T> getList(
            BResourceDefinition definition,
            Class<T> documentClass,
            List<FilterCriterion> filters,
            int limit,
            int offset);

    void delete(BResourceDefinition definition, Class<? extends BaobabDocument> documentClass, String name);
}
